package dev.bwdesigngroup.lint.designer;

import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import dev.bwdesigngroup.lint.common.IgnitionLintConstants;
import dev.bwdesigngroup.lint.common.ResourceFile;
import dev.bwdesigngroup.lint.common.TextIndex;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.FixResult;
import dev.bwdesigngroup.lint.designer.editor.ScriptEditors;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Applies fixes as unsaved changes the user reviews and saves like any other edit. The fix is
 * computed by the gateway on the text the Designer has now; an open script editor takes it as one
 * undoable edit, anything else is written into the project's resource (open editors reload it).
 */
public final class Fixer {
    private static final Logger logger =
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Designer.Fixer");
    private static final Pattern SUPPRESSION =
            Pattern.compile("#\\s*iglint:\\s*ignore\\[([^\\]]*)]");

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
        run(Map.of(file, finding.fingerprint()));
    }

    /** Applies every safe fix of the files the findings are in. */
    public void fixAll(List<Finding> findings) {
        Map<ResourceFile, String> byFile = new LinkedHashMap<>();
        for (Finding f : findings) {
            ResourceFile file = fileOf(f);
            if (file != null && f.hasSafeFix()) {
                byFile.put(file, null);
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

    /** Adds {@code # iglint: ignore[CODE]} to the end of the finding's line. */
    public void suppress(Finding finding) {
        ResourceFile file = fileOf(finding);
        if (file == null) {
            return;
        }
        Optional<String> text = currentText(file);
        if (text.isEmpty()) {
            return;
        }
        String updated = withSuppression(text.get(), finding.line(), finding.code());
        if (updated == null) {
            status(I18n.get("fix.failed", finding.code()));
            return;
        }
        write(file, updated);
        changed.run();
    }

    /**
     * The text with a suppression of {@code code} at the end of a 1-based line, joining an existing
     * {@code # iglint: ignore[...]} on that line; null when the line does not exist.
     */
    public static String withSuppression(String text, int line, String code) {
        TextIndex index = new TextIndex(text);
        if (line < 1 || line > index.lineCount()) {
            return null;
        }
        int start = index.offset(line, 1);
        int end = index.lineEnd(line);
        String newline = "";
        String body = text.substring(start, end);
        if (body.endsWith("\n")) {
            newline = body.endsWith("\r\n") ? "\r\n" : "\n";
            body = body.substring(0, body.length() - newline.length());
        }
        Matcher m = SUPPRESSION.matcher(body);
        String result;
        if (m.find()) {
            String codes = m.group(1).trim();
            for (String existing : codes.split("\\s*,\\s*")) {
                if (existing.equals(code)) {
                    return text;
                }
            }
            String joined = codes.isEmpty() ? code : codes + ", " + code;
            result = body.substring(0, m.start(1)) + joined + body.substring(m.end(1));
        } else {
            String trimmed = body.stripTrailing();
            result = trimmed + "  # iglint: ignore[" + code + "]";
        }
        return text.substring(0, start) + result + newline + text.substring(end);
    }

    private ResourceFile fileOf(Finding f) {
        ResourcePath path = ProjectFiles.resourcePath(f);
        return path == null || f.dataKey() == null ? null : files.file(path, f.dataKey());
    }

    /** Fixes files one after another: a fingerprint fixes one finding, null every safe fix. */
    private void run(Map<ResourceFile, String> work) {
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
                    for (Map.Entry<ResourceFile, String> e : work.entrySet()) {
                        ResourceFile file = e.getKey();
                        try {
                            String text = textForFix(file);
                            if (text == null) {
                                continue;
                            }
                            FixResult result =
                                    client.fix(file.projectPath(), text, e.getValue()).get();
                            if (result.error() != null) {
                                failure = result.error();
                                continue;
                            }
                            if (result.text() != null && !result.text().equals(text)) {
                                applied += result.applied();
                                String fixed = result.text();
                                SwingUtilities.invokeAndWait(() -> write(file, fixed));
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

    /** On the worker thread: an open view is committed first, then the text is read. */
    private String textForFix(ResourceFile file) throws Exception {
        ResourcePath path = ProjectFiles.resourcePath(file);
        if (perspective != null && perspective.isView(path)) {
            perspective.commitIfOpen(path);
        }
        String[] text = new String[1];
        SwingUtilities.invokeAndWait(() -> text[0] = currentText(file).orElse(null));
        return text[0];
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
