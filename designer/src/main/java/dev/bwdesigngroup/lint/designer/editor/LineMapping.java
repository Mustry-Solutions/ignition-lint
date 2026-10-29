package dev.bwdesigngroup.lint.designer.editor;

/**
 * Where a script file's lines appear in an editor that shows only part of the file: gateway event
 * scripts are stored with their {@code def} line and the body indented, while the editor shows the
 * body. The mapping is found by aligning the two texts: the editor's lines must be the file's lines
 * after {@code headerLines}, each with {@code indent} removed.
 */
record LineMapping(int headerLines, String indent) {
    static final LineMapping IDENTITY = new LineMapping(0, "");

    /** The mapping from the file to the editor's text, or null when they do not align. */
    static LineMapping align(String file, String editor) {
        if (file.equals(editor)) {
            return IDENTITY;
        }
        String[] f = file.split("\n", -1);
        String[] e = editor.split("\n", -1);
        for (int header = 0; header <= Math.min(4, f.length - 1); header++) {
            String indent = indentOf(f, e, header);
            if (indent != null && matches(f, e, header, indent)) {
                return new LineMapping(header, indent);
            }
        }
        return null;
    }

    private static String indentOf(String[] f, String[] e, int header) {
        for (int i = 0; i < e.length && header + i < f.length; i++) {
            String el = strip(e[i]);
            String fl = strip(f[header + i]);
            if (!el.isBlank() && fl.endsWith(el)) {
                String indent = fl.substring(0, fl.length() - el.length());
                return indent.isBlank() ? indent : null;
            }
        }
        return null;
    }

    private static boolean matches(String[] f, String[] e, int header, String indent) {
        int n = e.length;
        while (n > 0 && strip(e[n - 1]).isEmpty()) {
            n--;
        }
        if (header + n > f.length) {
            return false;
        }
        for (int i = 0; i < n; i++) {
            String el = strip(e[i]);
            String fl = strip(f[header + i]);
            if (el.isEmpty() ? !fl.isBlank() : !fl.equals(indent + el)) {
                return false;
            }
        }
        return true;
    }

    private static String strip(String line) {
        return line.endsWith("\r") ? line.substring(0, line.length() - 1) : line;
    }

    /** The editor line (1-based) of a file line, or -1 when it is a header line. */
    int editorLine(int fileLine) {
        int line = fileLine - headerLines;
        return line >= 1 ? line : -1;
    }

    /** The editor column (1-based) of a file column on a mapped line. */
    int editorColumn(int fileColumn) {
        return Math.max(1, fileColumn - indent.length());
    }
}
