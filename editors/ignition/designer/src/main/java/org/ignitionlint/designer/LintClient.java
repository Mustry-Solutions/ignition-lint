package org.ignitionlint.designer;

import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.ignitionlint.common.IgnitionLintConstants;
import org.ignitionlint.common.ResourceFile;
import org.ignitionlint.common.model.FileText;
import org.ignitionlint.common.model.Finding;
import org.ignitionlint.common.model.FixRequest;
import org.ignitionlint.common.model.FixResult;
import org.ignitionlint.common.model.LintRequest;
import org.ignitionlint.common.model.LintResult;
import org.ignitionlint.common.model.LinterStatus;
import org.ignitionlint.common.model.ProjectFindings;
import org.ignitionlint.common.model.Wire;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Designer's view of a project's findings: what the gateway found in the saved project, with
 * every file the Designer holds unsaved changes for replaced by a lint of that unsaved text.
 *
 * <p>Gateway calls run on two background threads: one asks for the status and the saved findings,
 * which can mean linting the whole project, and the other lints unsaved texts and fetches fixes and
 * rule docs, so the edits a user makes are linted while a project check runs. All state is read and
 * written on the {@code ui} executor (the EDT in the Designer), and listeners run there.
 *
 * <p>Files are named by their path inside the project folder ({@link ResourceFile#projectPath()}).
 *
 * <p>After a save, overlays give way to the saved findings once the gateway has linted the project
 * on a request made after that save. Saves are counted rather than timed, so the Designer's and the
 * gateway's clocks never meet.
 */
public final class LintClient {
    private static final Logger logger =
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Designer.Client");

    /** Sort order of findings: severity, then file, then position. */
    public static final Comparator<Finding> ORDER =
            Comparator.comparing(Finding::severity)
                    .thenComparing(LintClient::fileOf)
                    .thenComparingInt(Finding::line)
                    .thenComparingInt(Finding::column);

    /** Files per lint request; each file is one linter run on the gateway. */
    static final int LINT_BATCH = 10;

    /**
     * How often an idle Designer asks for its project's findings. The gateway re-lints on changes
     * only for projects a Designer used in its last 15 minutes, and the answer is a few bytes when
     * nothing changed.
     */
    static final long KEEPALIVE_MINUTES = 5;

    private final String project;
    private final LintGateway gateway;
    /** Status and saved findings. */
    private final ScheduledExecutorService checks;

    /** Lints of unsaved texts, fixes and rule docs. */
    private final ExecutorService io;

    private final Executor ui;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private LinterStatus status;
    private ProjectFindings saved;
    private Map<String, List<Finding>> savedByFile = Map.of();
    private final Map<String, Overlay> overlays = new HashMap<>();
    private final Map<String, String> inFlight = new HashMap<>();
    private Set<String> hidden = Set.of();
    /** Saves of the project in this Designer, and the save the saved findings reflect. */
    private long saves;

    private long settledSaves;
    private String savedError;
    private String lintError;
    private final Map<String, String> fileErrors = new LinkedHashMap<>();
    private boolean fetching;
    private boolean fetchAgain;
    private boolean fetchAgainForced;
    private List<Finding> effective;
    private boolean stopped;

    /**
     * Findings of one unsaved text of a file.
     *
     * @param generation the number of saves when the text was sent
     */
    private record Overlay(String text, List<Finding> findings, long generation) {}

    public LintClient(String project, LintGateway gateway, Executor ui) {
        this.project = project;
        this.gateway = gateway;
        this.ui = ui;
        this.checks =
                Executors.newSingleThreadScheduledExecutor(
                        r -> {
                            Thread t = new Thread(r, "IgnitionLint-client-checks");
                            t.setDaemon(true);
                            return t;
                        });
        this.io =
                Executors.newSingleThreadExecutor(
                        r -> {
                            Thread t = new Thread(r, "IgnitionLint-client");
                            t.setDaemon(true);
                            return t;
                        });
    }

    public String project() {
        return project;
    }

    /** Subscribes to the gateway's notifications and fetches the status and saved findings. */
    public void start() {
        gateway.subscribe(this::onPush);
        checks.execute(
                () -> {
                    LinterStatus s = call(() -> gateway.status(), LinterStatus.class);
                    ui.execute(
                            () -> {
                                status = s;
                                changed();
                            });
                });
        refreshSaved(false);
        checks.scheduleWithFixedDelay(
                () -> ui.execute(() -> refreshSaved(false)),
                KEEPALIVE_MINUTES,
                KEEPALIVE_MINUTES,
                TimeUnit.MINUTES);
    }

    public void stop() {
        stopped = true;
        gateway.unsubscribe();
        checks.shutdownNow();
        io.shutdownNow();
        listeners.clear();
    }

    public void addListener(Runnable listener) {
        listeners.add(listener);
    }

    public void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    /** The gateway's linter status, or null before it answered. */
    public LinterStatus status() {
        return status;
    }

    /**
     * Why linting failed (a configuration error, the linter missing, a file it gave up on), or
     * null.
     */
    public String error() {
        if (status != null && !status.available()) {
            return status.reason();
        }
        if (savedError != null) {
            return savedError;
        }
        if (lintError != null) {
            return lintError;
        }
        return fileErrors.isEmpty() ? null : fileErrors.values().iterator().next();
    }

    /** Whether a lint is running. */
    public boolean isBusy() {
        return fetching || !inFlight.isEmpty();
    }

    /** Whether the saved findings arrived at least once. */
    public boolean isReady() {
        return saved != null;
    }

    /** Every current finding of the project, sorted by {@link #ORDER}. */
    public List<Finding> findings() {
        if (effective == null) {
            List<Finding> all = new ArrayList<>();
            for (Map.Entry<String, List<Finding>> e : savedByFile.entrySet()) {
                if (!overlays.containsKey(e.getKey()) && !hidden.contains(e.getKey())) {
                    all.addAll(e.getValue());
                }
            }
            for (Map.Entry<String, Overlay> e : overlays.entrySet()) {
                if (!hidden.contains(e.getKey())) {
                    all.addAll(e.getValue().findings());
                }
            }
            all.sort(ORDER);
            effective = Collections.unmodifiableList(all);
        }
        return effective;
    }

    /** The current findings of one file. */
    public List<Finding> findingsFor(String file) {
        if (hidden.contains(file)) {
            return List.of();
        }
        Overlay overlay = overlays.get(file);
        List<Finding> list = overlay != null ? overlay.findings() : savedByFile.get(file);
        return list == null ? List.of() : list;
    }

    /**
     * The text the findings of a file were computed on, when it was an unsaved text; null when they
     * are the saved file's.
     */
    public String lintedText(String file) {
        Overlay overlay = overlays.get(file);
        return overlay == null ? null : overlay.text();
    }

    public Counts counts() {
        return Counts.of(findings());
    }

    /** Asks the gateway for the saved findings; {@code force} lints the project again first. */
    public void refreshSaved(boolean force) {
        if (stopped) {
            return;
        }
        if (fetching) {
            fetchAgain = true;
            fetchAgainForced |= force;
            return;
        }
        fetching = true;
        long known = force || saved == null ? -1 : saved.revision();
        // a forced lint starts after every save made so far, so its answer reflects them
        long settles = force ? saves : -1;
        changed();
        checks.execute(
                () -> {
                    ProjectFindings result;
                    String failure = null;
                    try {
                        result =
                                Wire.GSON.fromJson(
                                        gateway.projectFindings(project, known, force),
                                        ProjectFindings.class);
                    } catch (Exception e) {
                        result = null;
                        failure = message(e);
                    }
                    ProjectFindings r = result;
                    String f = failure;
                    ui.execute(() -> applySaved(r, f, settles));
                });
    }

    private void applySaved(ProjectFindings result, String failure, long settles) {
        fetching = false;
        if (result != null) {
            savedError = result.error();
            if (result.error() == null && settles > settledSaves) {
                settledSaves = settles;
            }
            if (result.findings() != null) {
                saved = result;
                savedByFile = byFile(result.findings());
            } else if (saved != null) {
                // unchanged: same revision as the one held
                saved =
                        new ProjectFindings(
                                saved.project(),
                                saved.revision(),
                                result.checkedAt(),
                                saved.durationMs(),
                                saved.findings(),
                                null);
            }
            dropSettledOverlays();
        } else {
            savedError = failure;
        }
        if (fetchAgain) {
            boolean force = fetchAgainForced;
            fetchAgain = false;
            fetchAgainForced = false;
            refreshSaved(force);
        }
        changed();
    }

    private void onPush(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            if (project.equals(o.get("project").getAsString())) {
                refreshSaved(false);
            }
        } catch (RuntimeException e) {
            logger.debug("Ignoring notification {}", json, e);
        }
    }

    /** The project was saved; overlays give way once the gateway linted the saved files. */
    public void projectSaved() {
        saves++;
        refreshSaved(true);
    }

    /**
     * The Designer's unsaved texts, by file. Files whose text changed since their last lint are
     * linted; files that are no longer unsaved go back to the saved findings once the gateway has
     * linted them after the last save.
     *
     * @param deleted whether a file's resource was deleted (or renamed away) in the Designer
     */
    public void sync(Map<String, String> unsaved, Predicate<String> deleted) {
        Set<String> hiddenFiles = new HashSet<>();
        for (String file : savedByFile.keySet()) {
            if (deleted.test(file)) {
                hiddenFiles.add(file);
            }
        }
        boolean dirty = !hidden.equals(hiddenFiles);
        hidden = Set.copyOf(hiddenFiles);
        Map<String, String> toLint = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : unsaved.entrySet()) {
            Overlay overlay = overlays.get(e.getKey());
            if (overlay != null && overlay.text().equals(e.getValue())) {
                continue;
            }
            if (e.getValue().equals(inFlight.get(e.getKey()))) {
                continue;
            }
            toLint.put(e.getKey(), e.getValue());
        }
        for (String file : new HashSet<>(overlays.keySet())) {
            if (!unsaved.containsKey(file) && settled()) {
                overlays.remove(file);
                dirty = true;
            }
        }
        if (fileErrors.keySet().removeIf(file -> !unsaved.containsKey(file))) {
            dirty = true;
        }
        if (!toLint.isEmpty()) {
            lint(toLint);
        }
        if (dirty) {
            changed();
        }
    }

    /** Lints one file's text now, whether or not it differs from what was linted last. */
    public void lintNow(String file, String text) {
        lint(Map.of(file, text));
    }

    /** Whether the saved findings reflect every save made in this Designer. */
    private boolean settled() {
        return saved != null && settledSaves >= saves;
    }

    private void dropSettledOverlays() {
        // An overlay stays while its file is unsaved; sync() removes the rest once settled.
        if (!settled()) {
            return;
        }
        overlays.entrySet().removeIf(e -> e.getValue().generation() < settledSaves);
    }

    /** Sends the texts in batches of {@link #LINT_BATCH}, so a big change never hits a limit. */
    private void lint(Map<String, String> files) {
        if (stopped) {
            return;
        }
        inFlight.putAll(files);
        changed();
        List<Map.Entry<String, String>> all = new ArrayList<>(files.entrySet());
        for (int from = 0; from < all.size(); from += LINT_BATCH) {
            Map<String, String> batch = new LinkedHashMap<>();
            for (Map.Entry<String, String> e :
                    all.subList(from, Math.min(all.size(), from + LINT_BATCH))) {
                batch.put(e.getKey(), e.getValue());
            }
            lintBatch(batch);
        }
    }

    private void lintBatch(Map<String, String> files) {
        List<FileText> texts = new ArrayList<>();
        files.forEach((file, text) -> texts.add(new FileText(file, text)));
        String request = Wire.GSON.toJson(new LintRequest(project, texts));
        long generation = saves;
        io.execute(
                () -> {
                    LintResult result;
                    try {
                        result = Wire.GSON.fromJson(gateway.lint(request), LintResult.class);
                    } catch (Exception e) {
                        result = new LintResult(List.of(), message(e));
                    }
                    LintResult r = result;
                    ui.execute(() -> applyLint(files, r, generation));
                });
    }

    private void applyLint(Map<String, String> requested, LintResult result, long generation) {
        lintError = result.error();
        Map<String, LintResult.FileFindings> byFile = new HashMap<>();
        if (result.files() != null) {
            for (LintResult.FileFindings f : result.files()) {
                byFile.put(f.file(), f);
            }
        }
        for (Map.Entry<String, String> e : requested.entrySet()) {
            String file = e.getKey();
            if (!e.getValue().equals(inFlight.get(file))) {
                // a newer text was sent since; its answer will come
                continue;
            }
            inFlight.remove(file);
            LintResult.FileFindings f = byFile.get(file);
            if (f == null) {
                continue;
            }
            if (f.error() != null) {
                // the saved findings stand in, placed in the current text, until the next lint
                fileErrors.put(file, f.error());
                overlays.remove(file);
                continue;
            }
            fileErrors.remove(file);
            List<Finding> sorted = new ArrayList<>(f.findings());
            sorted.sort(ORDER);
            overlays.put(file, new Overlay(e.getValue(), List.copyOf(sorted), generation));
        }
        // a text sent before a save the saved findings already reflect, answered after them
        dropSettledOverlays();
        changed();
    }

    /** Asks the gateway to fix findings in a file's text, off the EDT. */
    public CompletableFuture<FixResult> fix(
            String file, String text, List<FixRequest.Target> targets) {
        String request = Wire.GSON.toJson(new FixRequest(project, file, text, targets));
        return CompletableFuture.supplyAsync(
                () -> {
                    try {
                        return Wire.GSON.fromJson(gateway.fix(request), FixResult.class);
                    } catch (Exception e) {
                        return new FixResult(null, 0, message(e));
                    }
                },
                io);
    }

    /** The rule's Markdown documentation, off the EDT. */
    public CompletableFuture<String> ruleDocs(String code) {
        return CompletableFuture.supplyAsync(
                () -> {
                    try {
                        return gateway.ruleDocs(code);
                    } catch (Exception e) {
                        return null;
                    }
                },
                io);
    }

    private void changed() {
        effective = null;
        for (Runnable l : listeners) {
            try {
                l.run();
            } catch (RuntimeException e) {
                logger.warn("Findings listener failed", e);
            }
        }
    }

    /** Groups findings by their project file. */
    static Map<String, List<Finding>> byFile(List<Finding> findings) {
        Map<String, List<Finding>> out = new HashMap<>();
        for (Finding f : findings) {
            out.computeIfAbsent(fileOf(f), k -> new ArrayList<>()).add(f);
        }
        out.replaceAll((k, v) -> List.copyOf(v));
        return out;
    }

    /** The project-relative file of a finding. */
    public static String fileOf(Finding f) {
        if (f.isProjectResource() && f.dataKey() != null) {
            return new ResourceFile(
                            f.project(), f.moduleId(), f.typeId(), f.resourcePath(), f.dataKey())
                    .projectPath();
        }
        return f.file() == null ? "" : f.file();
    }

    private interface Call {
        String run() throws Exception;
    }

    private static <T> T call(Call call, Class<T> type) {
        try {
            return Wire.GSON.fromJson(call.run(), type);
        } catch (Exception e) {
            logger.debug("Gateway call failed", e);
            return null;
        }
    }

    private static String message(Exception e) {
        Throwable t = e;
        while (t.getCause() != null && t.getMessage() == null) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    /** For tests: waits for queued gateway calls, including calls their answers queue. */
    void drain() throws InterruptedException {
        drain(checks);
        drain(io);
        drain(checks);
    }

    private static void drain(Executor executor) throws InterruptedException {
        CompletableFuture<Void> f = CompletableFuture.runAsync(() -> {}, executor);
        try {
            f.get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new InterruptedException(e.toString());
        }
    }
}
