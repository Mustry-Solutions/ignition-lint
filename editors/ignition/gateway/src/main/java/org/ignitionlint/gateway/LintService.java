package org.ignitionlint.gateway;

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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.regex.Pattern;
import org.ignitionlint.common.IgnitionLintConstants;
import org.ignitionlint.common.JsonStrings;
import org.ignitionlint.common.ResourceFile;
import org.ignitionlint.common.TextIndex;
import org.ignitionlint.common.model.FileText;
import org.ignitionlint.common.model.Finding;
import org.ignitionlint.common.model.FixRequest;
import org.ignitionlint.common.model.FixResult;
import org.ignitionlint.common.model.LintRequest;
import org.ignitionlint.common.model.LintResult;
import org.ignitionlint.common.model.LinterStatus;
import org.ignitionlint.common.model.ProjectFindings;
import org.ignitionlint.gateway.linter.Diagnostic;
import org.ignitionlint.gateway.linter.Findings;
import org.ignitionlint.gateway.linter.FixEdits;
import org.ignitionlint.gateway.linter.Linter;
import org.ignitionlint.gateway.linter.LinterJson;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lints projects in the gateway data folder and keeps their saved findings.
 *
 * <p>The saved findings of a project are cached with a revision. When any project changes on the
 * gateway (a Designer saves, a scan picks up files), every cached project is marked stale, since
 * the linter checks references across the whole workspace; projects a Designer used in the last
 * {@link #ACTIVE_WINDOW} are linted again shortly after. Every completed lint tells the Designers,
 * whichever request started it. A lint never runs under a project's state lock, so project events
 * never wait for one.
 *
 * <p>The linter's configuration (the files listed in {@link #CONFIG_FILES}, in the project folder
 * or any folder above it up to the data folder) is not a project resource, so changing it raises no
 * project event. Every {@link #CONFIG_POLL_MS}, {@link #checkConfiguration()} looks for changes to
 * it and lints those projects again.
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
            List.of(
                    "ignition-lint.toml",
                    ".ignition-lint.toml",
                    "iglint.toml",
                    ".iglint.toml",
                    "pyproject.toml",
                    ".ignition-lint-baseline.json",
                    ".iglint-baseline.json");

    static final long CONFIG_POLL_MS = 3000;

    private static final Pattern RULE = Pattern.compile("[A-Za-z][A-Za-z0-9-]{0,63}");

    /** Tells Designers that a project's saved findings changed. */
    public interface Notifier {
        void findingsChanged(String project, long revision) throws Exception;
    }

    private final AtomicBoolean fallbackLogged = new AtomicBoolean();
    private final Path dataDir;
    private final Path cacheDir;
    private final Linter linter;
    private final LinterStatus status;
    private final Notifier notifier;
    private final ScheduledExecutorService scheduler;
    private final int threads;
    /** Seeded with the clock, so a revision a Designer holds is not reused after a restart. */
    private final AtomicLong revisions = new AtomicLong(System.currentTimeMillis());

    private final Map<String, State> states = new ConcurrentHashMap<>();
    private final Map<String, String> ruleDocs = new ConcurrentHashMap<>();

    /** The cached findings of one project; fields are guarded by the state's monitor. */
    private static final class State {
        /** Held while the project is linted: one lint of a project at a time. */
        final ReentrantLock linting = new ReentrantLock();

        ProjectFindings current;
        boolean stale = true;
        String configStamp;
        long lastRequested;
        ScheduledFuture<?> recheck;

        boolean isFresh(String stamp) {
            return current != null && !stale && stamp.equals(configStamp);
        }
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
        State state = touch(project);
        ProjectFindings result = currentOrLint(project, state, force);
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

    /** The project's state, marked as used by a Designer now. */
    private State touch(String project) {
        State state = states.computeIfAbsent(project, p -> new State());
        synchronized (state) {
            state.lastRequested = System.currentTimeMillis();
        }
        return state;
    }

    /**
     * The project's findings, linted first when they are stale, its configuration changed or {@code
     * force} is set. Changes that arrive during a lint mark the project stale again, so the next
     * request lints the newer files.
     */
    private ProjectFindings currentOrLint(String project, State state, boolean force) {
        String stamp = configStamp(project);
        synchronized (state) {
            if (!force && state.isFresh(stamp)) {
                return state.current;
            }
        }
        ProjectFindings result;
        state.linting.lock();
        try {
            synchronized (state) {
                // another request may have linted it while this one waited
                if (!force && state.isFresh(stamp)) {
                    return state.current;
                }
                state.stale = false;
                state.configStamp = stamp;
            }
            result = check(project);
            synchronized (state) {
                state.current = result;
            }
        } finally {
            state.linting.unlock();
        }
        try {
            notifier.findingsChanged(project, result.revision());
        } catch (Exception e) {
            logger.debug("Could not notify Designers about {}", project, e);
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
        synchronized (state) {
            state.recheck = null;
        }
        // linted (and notified) already when a request got there first
        currentOrLint(project, state, false);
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
        touch(request.project());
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
     * Fixes findings in the Designer's text, one after another. Each fix is computed again on the
     * text the previous fixes left, so it is the fix the linter makes now.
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
        if (request.targets() == null || request.targets().isEmpty()) {
            return new FixResult(null, 0, "nothing to fix");
        }
        if (request.targets().size() > MAX_FILES) {
            return new FixResult(null, 0, "at most " + MAX_FILES + " fixes per request");
        }
        touch(request.project());
        String dataPath = resource.dataPath();
        String current = text;
        int applied = 0;
        String failure = null;
        try {
            for (FixRequest.Target target : request.targets()) {
                Diagnostic d = nearest(lintText(dataPath, current), dataPath, target);
                if (d == null) {
                    failure = "The finding is no longer there.";
                } else if (d.fix() == null || "display-only".equals(d.fix().applicability())) {
                    failure = "This finding has no automatic fix.";
                } else {
                    try {
                        current = FixEdits.apply(current, dataPath, d.fix());
                        applied++;
                    } catch (IllegalArgumentException e) {
                        failure = "The fix cannot be applied here: " + e.getMessage();
                    }
                }
            }
        } catch (LintException e) {
            failure = e.getMessage();
        }
        return applied == 0
                ? new FixResult(null, 0, failure)
                : new FixResult(current, applied, null);
    }

    /**
     * The finding a target names: its fingerprint, and of several with that fingerprint the one
     * nearest the target's position.
     */
    static Diagnostic nearest(List<Diagnostic> diagnostics, String dataPath, FixRequest.Target t) {
        Diagnostic best = null;
        long bestDistance = Long.MAX_VALUE;
        for (Diagnostic d : diagnostics) {
            if (t.fingerprint() == null
                    || !t.fingerprint().equals(d.fingerprint())
                    || !dataPath.equals(Findings.normalize(d.filename()))) {
                continue;
            }
            long distance = 0;
            if (t.line() > 0 && d.location() != null) {
                distance =
                        Math.abs((long) d.location().row() - t.line()) * 1_000_000L
                                + Math.abs((long) d.location().column() - Math.max(1, t.column()));
            }
            if (distance < bestDistance) {
                best = d;
                bestDistance = distance;
            }
        }
        return best;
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

    /** Saved checks and Designer edits share one gateway version and one fallback notice. */
    String takeGatewayNotice(String stderr) {
        if (stderr != null && !stderr.isEmpty() && !fallbackLogged.get()) {
            for (String line : stderr.lines().toList()) {
                if (line.startsWith("warning: no exact API data for gateway version ")
                        && fallbackLogged.compareAndSet(false, true)) {
                    return line;
                }
            }
        }
        return null;
    }

    /** The error of a run, or null when it produced its report. */
    private String failure(Linter.Result run) {
        if (run.exitCode() == 0 || run.exitCode() == 1) {
            String notice = takeGatewayNotice(run.stderr());
            if (notice != null) {
                logger.warn("{}", notice);
            }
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
