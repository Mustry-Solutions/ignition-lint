package dev.bwdesigngroup.lint.gateway.linter;

import dev.bwdesigngroup.lint.common.JsonStrings;
import dev.bwdesigngroup.lint.common.ResourceFile;
import dev.bwdesigngroup.lint.common.TextIndex;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;
import java.util.function.Function;

/** Turns the linter's diagnostics into {@link Finding}s located in Designer resources. */
public final class Findings {
    private Findings() {}

    /**
     * @param texts the text of a file by its data-relative path, or null when it is not available
     *     (offsets are then -1)
     */
    public static Finding of(Diagnostic d, Function<String, TextIndex> texts) {
        return of(d, texts, f -> null);
    }

    /**
     * @param strings the string literals of a JSON file by its data-relative path, or null; used to
     *     attach the script or expression a finding inside a view is in
     */
    public static Finding of(
            Diagnostic d,
            Function<String, TextIndex> texts,
            Function<String, JsonStrings> strings) {
        String file = normalize(d.filename());
        ResourceFile resource = ResourceFile.parseDataPath(file);
        int line = d.location() == null ? 1 : d.location().row();
        int column = d.location() == null ? 1 : d.location().column();
        int endLine = d.endLocation() == null ? line : d.endLocation().row();
        int endColumn = d.endLocation() == null ? column : d.endLocation().column();
        int offset = -1;
        int length = -1;
        TextIndex index = file == null ? null : texts.apply(file);
        if (index != null) {
            offset = index.offset(line, column);
            length = Math.max(0, index.offset(endLine, endColumn) - offset);
        }
        Finding.Fix fix = null;
        if (d.fix() != null) {
            fix =
                    new Finding.Fix(
                            d.fix().applicability(),
                            d.fix().message(),
                            reason(d.fix().unsafeReason()));
        }
        Finding.Embedded embedded = null;
        if (offset >= 0 && file != null && file.endsWith(".json") && isElement(d.nodePath())) {
            JsonStrings literals = strings.apply(file);
            JsonStrings.Decoded decoded =
                    literals == null ? null : literals.decodeAt(offset, Math.max(0, length));
            if (decoded != null) {
                embedded =
                        new Finding.Embedded(decoded.value(), decoded.offset(), decoded.length());
            }
        }
        return new Finding(
                d.code(),
                d.name(),
                Severity.parse(d.severity()),
                d.message(),
                file,
                resource == null ? projectOf(file) : resource.project(),
                resource == null ? null : resource.moduleId(),
                resource == null ? null : resource.typeId(),
                resource == null ? null : resource.resourcePath(),
                resource == null ? null : resource.dataKey(),
                line,
                column,
                endLine,
                endColumn,
                offset,
                length,
                d.nodePath(),
                d.fingerprint(),
                fix,
                d.url(),
                embedded);
    }

    /**
     * Whether a node path names something an editor of its own shows (after {@code @}: a binding,
     * transform, event action, component script or change script), rather than a property value.
     */
    static boolean isElement(String nodePath) {
        return nodePath != null && nodePath.indexOf('@') >= 0;
    }

    private static String reason(Diagnostic.UnsafeReason r) {
        if (r == null || r.message() == null) {
            return null;
        }
        if (r.what() == null) {
            return r.message();
        }
        StringBuilder b = new StringBuilder(r.message()).append(": `").append(r.what()).append('`');
        if (r.filename() != null) {
            b.append(" in ").append(normalize(r.filename()));
            if (r.location() != null) {
                b.append(':').append(r.location().row());
            }
        }
        return b.toString();
    }

    /** {@code projects/<name>/...} to {@code name}; null for anything else. */
    static String projectOf(String file) {
        if (file == null || !file.startsWith(ResourceFile.PROJECTS_DIR + "/")) {
            return null;
        }
        int start = ResourceFile.PROJECTS_DIR.length() + 1;
        int end = file.indexOf('/', start);
        return end < 0 ? null : file.substring(start, end);
    }

    /** Forward slashes, no leading {@code ./}. */
    public static String normalize(String path) {
        if (path == null) {
            return null;
        }
        String p = path.replace('\\', '/');
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        return p;
    }
}
