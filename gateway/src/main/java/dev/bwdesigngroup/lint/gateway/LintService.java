package dev.bwdesigngroup.lint.gateway;

import dev.bwdesigngroup.lint.common.IgnitionLintConstants;
import dev.bwdesigngroup.lint.common.JsonStrings;
import dev.bwdesigngroup.lint.common.ResourceFile;
import dev.bwdesigngroup.lint.common.TextIndex;
import dev.bwdesigngroup.lint.common.model.FileText;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.FixRequest;
import dev.bwdesigngroup.lint.common.model.FixResult;
import dev.bwdesigngroup.lint.common.model.LintRequest;
import dev.bwdesigngroup.lint.common.model.LintResult;
import dev.bwdesigngroup.lint.common.model.LinterStatus;
import dev.bwdesigngroup.lint.common.model.ProjectFindings;
import dev.bwdesigngroup.lint.gateway.linter.Diagnostic;
import dev.bwdesigngroup.lint.gateway.linter.Findings;
import dev.bwdesigngroup.lint.gateway.linter.FixEdits;
import dev.bwdesigngroup.lint.gateway.linter.Linter;
import dev.bwdesigngroup.lint.gateway.linter.LinterJson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lints projects in the gateway data folder and keeps their saved findings.
 *
 * <p>The saved findings of a project are cached with a revision. When any project changes on the
 * gateway (a Designer saves, a scan picks up files), every cached project is marked stale, since
 * the linter checks references across the whole workspace; projects a Designer asked for in the
 * last {@link #ACTIVE_WINDOW} are linted again shortly after and their Designers are told.
 *
 * <p>The linter's configuration ({@code iglint.toml} and the files listed in {@link #CONFIG_FILES},
 * in the project folder or any folder above it up to the data folder) is not a project resource, so
 * changing it raises no project event. {@link #checkConfiguration()} looks for changes to it every
 * {@link #CONFIG_POLL_MS} and lints those projects again.
 *
 * <p>Unsaved Designer edits never touch the disk: each file is linted from standard input under its
 * own path, so the rest of the workspace is what the gateway saved.
 */
public final class LintService {
    private static final Logger logger =
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Gateway.Service");

    /** How long after a Designer last asked for a project it is linted again on changes. */
    static final Duration ACTIVE_WINDOW = Duration.ofMinutes(15);

    static final Duration CHECK_TIMEOUT = Duration.ofMinutes(3);
    static final Duration FILE_TIMEOUT = Duration.ofSeconds(30);
    static final long RECHECK_DELAY_MS = 750;
    static final int MAX_FILES = 50;
    static final int MAX_FILE_CHARS = 16 * 1024 * 1024;

    /** Files that change what the linter reports for a project in their folder or below it. */
    static final List<String> CONFIG_FILES =
            List.of("iglint.toml", ".iglint.toml", "pyproject.toml", ".iglint-baseline.json");

    static final long CONFIG_POLL_MS = 3000;

    private static final Pattern RULE = Pattern.compile("[A-Za-z][A-Za-z0-9-]{0,63}");
    private static final Pattern FIXED = Pattern.compile("Fixed (\\d+) (?:issue|error|finding)");

    /** Tells Designers that a project's saved findings changed. */
    public interface Notifier {
        void findingsChanged(String project, long revision) throws Exception;
    }

    private final Path dataDir;
    private final Path cacheDir;
    private final Linter linter;
    private final LinterStatus status;
    private final Notifier notifier;
    private final ScheduledExecutorService scheduler;
    private final int threads;
    private final AtomicLong revisions = new AtomicLong();
    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final Map<String, String> ruleDocs = new ConcurrentHashMap<>();

    /** The cached findings of one project. */
    private static final class State {
        ProjectFindings current;
        boolean stale = true;
        String configStamp;
        long lastRequested;
        ScheduledFuture<?> recheck;
    }

    /**
     * @param linter null when the gateway cannot run the linter ({@code status} says why)
     */
    public LintService(
            Path dataDir,
            Path cacheDir,
            Linter linter,
            LinterStatus status,
            Notifier notifier,
            ScheduledExecutorService scheduler) {
        this.dataDir = dataDir;
        this.cacheDir = cacheDir;
        this.linter = linter;
        this.status = status;
        this.notifier = notifier;
        this.scheduler = scheduler;
        this.threads = Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
    }

    public LinterStatus status() {
        return status;
    }

    /**
     * The saved findings of a project. Lints the project when the cache is stale or {@code force}
     * is set; returns the cached result without its findings when {@code knownRevision} is still
     * current.
     */
    public ProjectFindings projectFindings(String project, long knownRevision, boolean force) {
        String problem = checkProject(project);
        if (problem != null) {
            return ProjectFindings.failed(project, 0, problem);
        }
        State state = states.computeIfAbsent(project, p -> new State());
        String stamp = configStamp(project);
        ProjectFindings result;
        synchronized (state) {
            state.lastRequested = System.currentTimeMillis();
            if (state.current == null || state.stale || force || !stamp.equals(state.configStamp)) {
                state.current = check(project);
                state.stale = false;
                state.configStamp = stamp;
            }
            result = state.current;
        }
        if (result.revision() == knownRevision && result.error() == null) {
            return new ProjectFindings(
                    project,
                    result.revision(),
                    result.checkedAt(),
                    result.durationMs(),
                    null,
                    null);
        }
        return result;
    }

    /**
     * A project changed on the gateway: every cached project is stale, and the ones Designers are
     * looking at are linted again after a short quiet period.
     */
    public void projectChanged(String project) {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, State> e : states.entrySet()) {
            State state = e.getValue();
            synchronized (state) {
                state.stale = true;
                if (now - state.lastRequested > ACTIVE_WINDOW.toMillis()) {
                    continue;
                }
                if (state.recheck != null) {
                    state.recheck.cancel(false);
                }
                String name = e.getKey();
                state.recheck =
                        scheduler.schedule(
                                () -> recheck(name), RECHECK_DELAY_MS, TimeUnit.MILLISECONDS);
            }
        }
        logger.debug(
                "Project {} changed; {} cached project(s) marked stale", project, states.size());
    }

    /** A project was deleted or renamed away. */
    public void projectRemoved(String project) {
        State state = states.remove(project);
        if (state != null) {
            synchronized (state) {
                if (state.recheck != null) {
                    state.recheck.cancel(false);
                }
            }
        }
        projectChanged(project);
    }

    private void recheck(String project) {
        State state = states.get(project);
        if (state == null) {
            return;
        }
        ProjectFindings result;
        synchronized (state) {
            state.recheck = null;
            if (!state.stale) {
                return;
            }
            state.configStamp = configStamp(project);
            result = check(project);
            state.current = result;
            state.stale = false;
        }
        try {
            notifier.findingsChanged(project, result.revision());
        } catch (Exception e) {
            logger.debug("Could not notify Designers about {}", project, e);
        }
    }

    /** Looks for configuration changes every {@link #CONFIG_POLL_MS}, until the scheduler stops. */
    public void watchConfiguration() {
        scheduler.scheduleWithFixedDelay(
                this::checkConfiguration, CONFIG_POLL_MS, CONFIG_POLL_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * Lints the projects Designers are looking at again when their configuration changed since they
     * were last linted, and tells their Designers.
     */
    void checkConfiguration() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, State> e : states.entrySet()) {
            String name = e.getKey();
            State state = e.getValue();
            try {
                if (now - state.lastRequested > ACTIVE_WINDOW.toMillis()) {
                    continue;
                }
                String stamp = configStamp(name);
                synchronized (state) {
                    if (state.current == null
                            || state.recheck != null
                            || stamp.equals(state.configStamp)) {
                        continue;
                    }
                    state.stale = true;
                    state.recheck =
                            scheduler.schedule(() -> recheck(name), 0, TimeUnit.MILLISECONDS);
                }
                logger.debug("The linter configuration of {} changed", name);
            } catch (RuntimeException ex) {
                logger.debug("Could not check the configuration of {}", name, ex);
            }
        }
    }

    /**
     * The paths, sizes and modification times of the configuration files that apply to a project,
     * from its folder up to the data folder.
     */
    String configStamp(String project) {
        StringBuilder stamp = new StringBuilder();
        Path dir = dataDir.resolve(ResourceFile.PROJECTS_DIR).resolve(project);
        while (dir != null && dir.startsWith(dataDir)) {
            for (String name : CONFIG_FILES) {
                Path file = dir.resolve(name);
                try {
                    BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class);
                    stamp.append(file)
                            .append(':')
                            .append(a.size())
                            .append(':')
                            .append(a.lastModifiedTime().toMillis())
                            .append('\n');
                } catch (IOException absent) {
                    // not there: nothing to stamp
                }
            }
            dir = dir.getParent();
        }
        return stamp.toString();
    }

    /** Lints the saved project. Never throws: failures come back as the result's error. */
    ProjectFindings check(String project) {
        long revision = revisions.incrementAndGet();
        if (linter == null) {
            return ProjectFindings.failed(project, revision, status.reason());
        }
        List<String> args = baseArgs();
        args.add("--output-format");
        args.add("json");
        args.add("--threads");
        args.add(Integer.toString(threads));
        args.add(ResourceFile.PROJECTS_DIR + "/" + project);
        Linter.Result run;
        try {
            run = linter.run(args, null, CHECK_TIMEOUT);
        } catch (IOException e) {
            logger.warn("Linting project {} failed: {}", project, e.getMessage());
            return ProjectFindings.failed(project, revision, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ProjectFindings.failed(project, revision, "interrupted");
        }
        String failure = failure(run);
        if (failure != null) {
            return ProjectFindings.failed(project, revision, failure);
        }
        List<Diagnostic> diagnostics;
        try {
            diagnostics = LinterJson.parse(new String(run.stdout(), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            return ProjectFindings.failed(project, revision, e.getMessage());
        }
        Map<String, TextIndex> texts = new HashMap<>();
        Function<String, TextIndex> fromDisk = file -> texts.computeIfAbsent(file, this::readIndex);
        Map<String, JsonStrings> strings = new HashMap<>();
        Function<String, JsonStrings> literals =
                file ->
                        strings.computeIfAbsent(
                                file,
                                f -> {
                                    TextIndex index = fromDisk.apply(f);
                                    return index == null ? null : new JsonStrings(index.text());
                                });
        List<Finding> findings = new ArrayList<>(diagnostics.size());
        for (Diagnostic d : diagnostics) {
            findings.add(Findings.of(d, fromDisk, literals));
        }
        logger.debug(
                "Linted project {} in {} ms: {} finding(s)",
                project,
                run.durationMs(),
                findings.size());
        return new ProjectFindings(
                project,
                revision,
                System.currentTimeMillis(),
                run.durationMs(),
                List.copyOf(findings),
                null);
    }

    /** Lints files with the Designer's text instead of the saved text. */
    public LintResult lint(LintRequest request) {
        if (request == null || request.files() == null) {
            return new LintResult(List.of(), "empty request");
        }
        String problem = checkProject(request.project());
        if (problem != null) {
            return new LintResult(List.of(), problem);
        }
        if (request.files().size() > MAX_FILES) {
            return new LintResult(List.of(), "at most " + MAX_FILES + " files per request");
        }
        List<LintResult.FileFindings> out = new ArrayList<>();
        for (FileText file : request.files()) {
            out.add(lintFile(request.project(), file));
        }
        return new LintResult(out, null);
    }

    private LintResult.FileFindings lintFile(String project, FileText file) {
        String path = file == null ? null : file.file();
        ResourceFile resource = ResourceFile.parseProjectPath(project, path);
        if (resource == null || !resource.isSafe()) {
            return new LintResult.FileFindings(path, List.of(), "not a project file: " + path);
        }
        String text = file.text() == null ? "" : file.text();
        if (text.length() > MAX_FILE_CHARS) {
            return new LintResult.FileFindings(path, List.of(), "file too large to lint");
        }
        try {
            List<Diagnostic> diagnostics = lintText(resource.dataPath(), text);
            TextIndex index = new TextIndex(text);
            JsonStrings literals =
                    resource.dataKey().endsWith(".json") ? new JsonStrings(text) : null;
            String dataPath = resource.dataPath();
            List<Finding> findings = new ArrayList<>();
            for (Diagnostic d : diagnostics) {
                if (dataPath.equals(Findings.normalize(d.filename()))) {
                    findings.add(
                            Findings.of(
                                    d,
                                    f -> dataPath.equals(f) ? index : null,
                                    f -> dataPath.equals(f) ? literals : null));
                }
            }
            return new LintResult.FileFindings(path, List.copyOf(findings), null);
        } catch (LintException e) {
            return new LintResult.FileFindings(path, List.of(), e.getMessage());
        }
    }

    /**
     * Fixes one finding (by fingerprint) or every safe fix of a file, in the Designer's text. The
     * fix is computed again on that text, so it is the fix the linter makes now.
     */
    public FixResult fix(FixRequest request) {
        if (request == null) {
            return new FixResult(null, 0, "empty request");
        }
        String problem = checkProject(request.project());
        if (problem != null) {
            return new FixResult(null, 0, problem);
        }
        ResourceFile resource = ResourceFile.parseProjectPath(request.project(), request.file());
        if (resource == null || !resource.isSafe()) {
            return new FixResult(null, 0, "not a project file: " + request.file());
        }
        String text = request.text() == null ? "" : request.text();
        if (text.length() > MAX_FILE_CHARS) {
            return new FixResult(null, 0, "file too large to fix");
        }
        try {
            return request.fingerprint() == null
                    ? fixAll(resource.dataPath(), text)
                    : fixOne(resource.dataPath(), text, request.fingerprint());
        } catch (LintException e) {
            return new FixResult(null, 0, e.getMessage());
        }
    }

    private FixResult fixOne(String dataPath, String text, String fingerprint)
            throws LintException {
        for (Diagnostic d : lintText(dataPath, text)) {
            if (!fingerprint.equals(d.fingerprint())) {
                continue;
            }
            if (d.fix() == null || "display-only".equals(d.fix().applicability())) {
                return new FixResult(null, 0, "This finding has no automatic fix.");
            }
            try {
                return new FixResult(FixEdits.apply(text, dataPath, d.fix()), 1, null);
            } catch (IllegalArgumentException e) {
                return new FixResult(null, 0, "The fix cannot be applied here: " + e.getMessage());
            }
        }
        return new FixResult(null, 0, "The finding is no longer there.");
    }

    private FixResult fixAll(String dataPath, String text) throws LintException {
        List<String> args = baseArgs();
        args.add("--fix");
        args.add("--stdin-filename");
        args.add(dataPath);
        Linter.Result run = runLinter(args, text);
        String failure = failure(run);
        if (failure != null) {
            throw new LintException(failure);
        }
        String fixed = new String(run.stdout(), StandardCharsets.UTF_8);
        if (fixed.equals(text)) {
            return new FixResult(null, 0, null);
        }
        Matcher m = FIXED.matcher(run.stderr());
        int applied = m.find() ? Integer.parseInt(m.group(1)) : 1;
        return new FixResult(fixed, applied, null);
    }

    /** The rule's documentation as Markdown, or null for an unknown rule. */
    public String ruleDocs(String code) {
        if (code == null || !RULE.matcher(code).matches() || linter == null) {
            return null;
        }
        String cached = ruleDocs.get(code);
        if (cached != null) {
            return cached;
        }
        try {
            Linter.Result run = linter.run(List.of("rule", code), null, FILE_TIMEOUT);
            if (run.exitCode() != 0) {
                return null;
            }
            String docs = new String(run.stdout(), StandardCharsets.UTF_8);
            ruleDocs.put(code, docs);
            return docs;
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private List<Diagnostic> lintText(String dataPath, String text) throws LintException {
        List<String> args = baseArgs();
        args.add("--output-format");
        args.add("json");
        args.add("--stdin-filename");
        args.add(dataPath);
        Linter.Result run = runLinter(args, text);
        String failure = failure(run);
        if (failure != null) {
            throw new LintException(failure);
        }
        try {
            return LinterJson.parse(new String(run.stdout(), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw new LintException(e.getMessage());
        }
    }

    private Linter.Result runLinter(List<String> args, String stdin) throws LintException {
        if (linter == null) {
            throw new LintException(status.reason());
        }
        try {
            return linter.run(args, stdin.getBytes(StandardCharsets.UTF_8), FILE_TIMEOUT);
        } catch (IOException e) {
            throw new LintException(e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LintException("interrupted");
        }
    }

    /** {@code check} with the options every run uses. */
    private List<String> baseArgs() {
        List<String> args = new ArrayList<>();
        args.add("check");
        args.add("--exit-zero");
        args.add("--color");
        args.add("never");
        args.add("--cache-dir");
        args.add(cacheDir.toString());
        return args;
    }

    /** The error of a run, or null when it produced its report. */
    private static String failure(Linter.Result run) {
        if (run.exitCode() == 0 || run.exitCode() == 1) {
            return null;
        }
        String message = run.stderr() == null ? "" : run.stderr().strip();
        if (message.isEmpty()) {
            message = "the linter exited with status " + run.exitCode();
        }
        String[] lines = message.split("\\R");
        return lines.length > 12 ? String.join("\n", List.of(lines).subList(0, 12)) : message;
    }

    /** Why a project name cannot be linted, or null. */
    private String checkProject(String project) {
        if (!ResourceFile.isSafeSegment(project)) {
            return "invalid project name";
        }
        if (!Files.isDirectory(dataDir.resolve(ResourceFile.PROJECTS_DIR).resolve(project))) {
            return "project " + project + " does not exist on this gateway";
        }
        return null;
    }

    private TextIndex readIndex(String dataRelative) {
        Path file = dataDir.resolve(dataRelative).normalize();
        if (!file.startsWith(dataDir)) {
            return null;
        }
        try {
            return new TextIndex(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static final class LintException extends Exception {
        LintException(String message) {
            super(message == null ? "the linter failed" : message);
        }
    }
}
