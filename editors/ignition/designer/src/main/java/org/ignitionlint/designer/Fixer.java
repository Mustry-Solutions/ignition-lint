package org.ignitionlint.designer;

import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.SwingUtilities;
import org.ignitionlint.common.IgnitionLintConstants;
import org.ignitionlint.common.ResourceFile;
import org.ignitionlint.common.TextIndex;
import org.ignitionlint.common.model.Finding;
import org.ignitionlint.common.model.FixRequest;
import org.ignitionlint.common.model.FixResult;
import org.ignitionlint.designer.editor.Placement;
import org.ignitionlint.designer.editor.ScriptEditors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies fixes as unsaved changes the user reviews and saves like any other edit. The fix is
 * computed by the gateway on the text the Designer has now; an open script editor takes it as one
 * undoable edit, anything else is written into the project's resource (open editors reload it). A
 * fix computed on a text that changed in the meantime is dropped rather than written over the
 * change.
 */
public final class Fixer {
    private static final Logger logger =
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Designer.Fixer");
    // Both names are accepted, but write iglint so a gateway with an older overridden binary
    // can still read suppressions made in the Designer.
    private static final String SUPPRESSION_MARKER = "iglint";
    private static final Pattern SUPPRESSION =
            Pattern.compile(
                    "#\\s*(?<marker>ignition-lint|iglint):\\s*ignore(?<file>-file)?\\s*(?:\\[(?<codes>[^\\]]*)])?");

    private final DesignerContext context;
    private final LintClient client;
    private final ProjectFiles files;
    private final ScriptEditors editors;
    private final PerspectiveBridge perspective;
    private final Runnable changed;
    private final ExecutorService worker =
            Executors.newSingleThreadExecutor(
                    r -> {
                        Thread t = new Thread(r, "IgnitionLint-fix");
                        t.setDaemon(true);
                        return t;
                    });

    /**
     * @param changed called on the EDT after a fix was written
     */
    public Fixer(
            DesignerContext context,
            LintClient client,
            ProjectFiles files,
            ScriptEditors editors,
            PerspectiveBridge perspective,
            Runnable changed) {
        this.context = context;
        this.client = client;
        this.files = files;
        this.editors = editors;
        this.perspective = perspective;
        this.changed = changed;
    }

    public void stop() {
        worker.shutdownNow();
    }

    /** Applies one finding's fix. */
    public void fix(Finding finding) {
        ResourceFile file = fileOf(finding);
        if (file == null || !finding.isFixable()) {
            return;
        }
        run(Map.of(file, List.of(finding)));
    }

    /** Applies the safe fixes of these findings (the ones the user sees), file by file. */
    public void fixAll(List<Finding> findings) {
        Map<ResourceFile, List<Finding>> byFile = new LinkedHashMap<>();
        for (Finding f : findings) {
            ResourceFile file = fileOf(f);
            if (file != null && f.hasSafeFix()) {
                byFile.computeIfAbsent(file, k -> new ArrayList<>()).add(f);
            }
        }
        run(byFile);
    }

    /** Whether a suppression comment can go on the finding's line. */
    public boolean canSuppress(Finding finding) {
        return finding.dataKey() != null
                && finding.dataKey().endsWith(".py")
                && fileOf(finding) != null;
    }

    /** Adds a suppression of the finding's code to the line it starts on in the current text. */
    public void suppress(Finding finding) {
        ResourceFile file = fileOf(finding);
        if (file == null) {
            return;
        }
        Optional<String> text = currentText(file);
        if (text.isEmpty()) {
            return;
        }
        int[] at = position(finding, file, text.get());
        if (at == null) {
            status(I18n.get("fix.failed", I18n.get("fix.gone")));
            return;
        }
        String updated = withSuppression(text.get(), at[0], finding.code());
        if (updated == null) {
            status(I18n.get("suppress.cannot", finding.code()));
            return;
        }
        write(file, updated);
        changed.run();
    }

    /**
     * The text with a suppression of {@code code} on a 1-based line. The linter reads a suppression
     * only at the start of a comment and only for findings that start on the comment's line: an
     * existing suppression comment there takes the code, another comment gets the suppression in
     * front of it. Null when the line does not exist, or ends inside a string or with a backslash
     * continuation, where a comment cannot go.
     */
    public static String withSuppression(String text, int line, String code) {
        List<PythonLines.Line> lines = PythonLines.of(text);
        if (line < 1 || line > lines.size()) {
            return null;
        }
        PythonLines.Line l = lines.get(line - 1);
        if (l.openEnd()) {
            return null;
        }
        int end = l.end() > l.start() && text.charAt(l.end() - 1) == '\r' ? l.end() - 1 : l.end();
        String suppression = "# " + SUPPRESSION_MARKER + ": ignore[" + code + "]";
        String result;
        if (l.comment() < 0) {
            result = text.substring(l.start(), end).stripTrailing() + "  " + suppression;
        } else {
            String comment = text.substring(l.comment(), end);
            Matcher m = SUPPRESSION.matcher(comment);
            boolean isSuppression =
                    m.lookingAt()
                            && (m.group("codes") != null
                                    || m.end() == comment.length()
                                    || comment.charAt(m.end()) == ' '
                                    || comment.charAt(m.end()) == '#');
            if (!isSuppression) {
                String before = text.substring(l.start(), l.comment()).stripTrailing();
                result = before + "  " + suppression + "  " + comment;
            } else if (m.group("file") != null) {
                // ignore-file: a file-wide suppression is the user's; leave the line alone
                return null;
            } else {
                int markerStart = l.comment() + m.start("marker");
                int markerEnd = l.comment() + m.end("marker");
                String prefix = text.substring(l.start(), markerStart) + SUPPRESSION_MARKER;
                String codeList = m.group("codes");
                if (codeList == null
                        || List.of(codeList.trim().split("\\s*,\\s*")).contains(code)) {
                    // A bare ignore or a list that includes the code already suppresses it.
                    result = prefix + text.substring(markerEnd, end);
                } else {
                    String codes = codeList.trim();
                    String joined = codes.isEmpty() ? code : codes + ", " + code;
                    int listStart = l.comment() + m.start("codes");
                    int listEnd = l.comment() + m.end("codes");
                    result =
                            prefix
                                    + text.substring(markerEnd, listStart)
                                    + joined
                                    + text.substring(listEnd, end);
                }
            }
        }
        return text.substring(0, l.start()) + result + text.substring(end);
    }

    /**
     * Where a finding is in the text the Designer has now (1-based line and column), carrying it
     * over from the text it was computed on; null when the edits since removed it. On the EDT.
     */
    private int[] position(Finding f, ResourceFile file, String now) {
        String linted = client.lintedText(file.projectPath());
        if (linted == null) {
            linted = files.committedText(file).orElse(now);
        }
        int offset = Placement.locate(f, linted, now);
        if (offset < 0) {
            return null;
        }
        TextIndex index = new TextIndex(now);
        return new int[] {index.lineOf(offset), index.columnOf(offset)};
    }

    private ResourceFile fileOf(Finding f) {
        ResourcePath path = ProjectFiles.resourcePath(f);
        return path == null || f.dataKey() == null ? null : files.file(path, f.dataKey());
    }

    /** The text a fix is computed on, and the findings to fix in it. */
    private record Prepared(String text, List<FixRequest.Target> targets) {}

    /** Fixes files one after another, each finding's fix computed on the current text. */
    private void run(Map<ResourceFile, List<Finding>> work) {
        if (work.isEmpty()) {
            return;
        }
        for (ResourceFile file : work.keySet()) {
            // Event script editors hold edits the project does not have until they commit.
            if (editors.isOpen(file) && editors.liveText(file).isEmpty()) {
                editors.commit(file);
            }
        }
        CompletableFuture.runAsync(
                () -> {
                    int applied = 0;
                    String failure = null;
                    for (Map.Entry<ResourceFile, List<Finding>> e : work.entrySet()) {
                        ResourceFile file = e.getKey();
                        try {
                            Prepared prepared = prepare(file, e.getValue());
                            if (prepared == null) {
                                continue;
                            }
                            FixResult result =
                                    client.fix(
                                                    file.projectPath(),
                                                    prepared.text(),
                                                    prepared.targets())
                                            .get();
                            if (result.error() != null) {
                                failure = result.error();
                                continue;
                            }
                            String fixed = result.text();
                            if (fixed == null || fixed.equals(prepared.text())) {
                                continue;
                            }
                            boolean[] written = new boolean[1];
                            SwingUtilities.invokeAndWait(
                                    () -> {
                                        // edits made while the fix was computed win
                                        if (prepared.text()
                                                .equals(currentText(file).orElse(null))) {
                                            write(file, fixed);
                                            written[0] = true;
                                        }
                                    });
                            if (written[0]) {
                                applied += result.applied();
                            } else {
                                failure = I18n.get("fix.changed");
                            }
                        } catch (Exception ex) {
                            failure = ex.getMessage();
                            logger.warn("Fixing {} failed", file.projectPath(), ex);
                        }
                    }
                    int total = applied;
                    String f = failure;
                    SwingUtilities.invokeLater(
                            () -> {
                                if (total > 0) {
                                    status(I18n.get("fix.done", total));
                                    changed.run();
                                } else if (f != null) {
                                    status(I18n.get("fix.failed", f));
                                } else {
                                    status(I18n.get("fix.nothing"));
                                }
                            });
                },
                worker);
    }

    /**
     * On the worker thread: an open view is committed first, then the text is read and the findings
     * located in it.
     */
    private Prepared prepare(ResourceFile file, List<Finding> findings) throws Exception {
        ResourcePath path = ProjectFiles.resourcePath(file);
        if (perspective != null && perspective.isView(path)) {
            perspective.commitIfOpen(path);
        }
        Prepared[] out = new Prepared[1];
        SwingUtilities.invokeAndWait(
                () -> {
                    String text = currentText(file).orElse(null);
                    if (text == null) {
                        return;
                    }
                    List<FixRequest.Target> targets = new ArrayList<>();
                    for (Finding f : findings) {
                        int[] at = position(f, file, text);
                        targets.add(
                                at == null
                                        ? new FixRequest.Target(f.fingerprint(), 0, 0)
                                        : new FixRequest.Target(f.fingerprint(), at[0], at[1]));
                    }
                    out[0] = new Prepared(text, targets);
                });
        return out[0];
    }

    /** On the EDT: the live text of an open script editor, else what the project holds. */
    private Optional<String> currentText(ResourceFile file) {
        Optional<String> live = editors.liveText(file);
        return live.isPresent() ? live : files.committedText(file);
    }

    /** On the EDT. */
    private void write(ResourceFile file, String text) {
        if (editors.replaceText(file, text)) {
            return;
        }
        try {
            files.write(file, text);
        } catch (Exception e) {
            logger.warn("Could not write the fix of {}", file.projectPath(), e);
            status(I18n.get("fix.failed", e.getMessage()));
        }
    }

    private void status(String message) {
        try {
            context.getStatusBar().setMessage(message);
        } catch (RuntimeException e) {
            logger.info(message);
        }
    }
}
