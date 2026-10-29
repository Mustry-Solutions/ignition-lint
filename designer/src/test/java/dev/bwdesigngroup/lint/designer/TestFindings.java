package dev.bwdesigngroup.lint.designer;

import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;

/** Findings for tests. */
public final class TestFindings {
    private TestFindings() {}

    public static Finding script(
            String code, Severity severity, String path, int line, int offset, int length) {
        return new Finding(
                code,
                code.toLowerCase(),
                severity,
                "message of " + code,
                "projects/Demo/ignition/script-python/" + path + "/code.py",
                "Demo",
                "ignition",
                "script-python",
                path,
                "code.py",
                line,
                1,
                line,
                1 + length,
                offset,
                length,
                path.replace('/', '.'),
                code + "@" + path + ":" + line,
                null,
                null,
                null);
    }

    public static Finding withSafeFix(Finding f) {
        return new Finding(
                f.code(),
                f.name(),
                f.severity(),
                f.message(),
                f.file(),
                f.project(),
                f.moduleId(),
                f.typeId(),
                f.resourcePath(),
                f.dataKey(),
                f.line(),
                f.column(),
                f.endLine(),
                f.endColumn(),
                f.offset(),
                f.length(),
                f.nodePath(),
                f.fingerprint(),
                new Finding.Fix("safe", "Fix it", null),
                f.url(),
                f.embedded());
    }

    public static Finding view(
            String code, String view, String nodePath, Finding.Embedded embedded) {
        return new Finding(
                code,
                code.toLowerCase(),
                Severity.WARNING,
                "message of " + code,
                "projects/Demo/com.inductiveautomation.perspective/views/" + view + "/view.json",
                "Demo",
                "com.inductiveautomation.perspective",
                "views",
                view,
                "view.json",
                3,
                5,
                3,
                8,
                40,
                3,
                nodePath,
                code + "@" + view,
                null,
                null,
                embedded);
    }
}
