package dev.bwdesigngroup.lint.common;

import java.util.Objects;

/**
 * A data file of a project resource as it lies on the gateway: {@code
 * projects/<project>/<moduleId>/<typeId>/<resource path>/<dataKey>}.
 *
 * <p>The resource path is the folder holding the file, relative to the resource type folder; it is
 * empty for singleton resources stored at the type root (page configuration, startup script).
 *
 * @param project the project folder name
 * @param resourcePath {@code /}-separated, possibly empty
 * @param dataKey the data file's name, e.g. {@code view.json} or {@code code.py}
 */
public record ResourceFile(
        String project, String moduleId, String typeId, String resourcePath, String dataKey) {

    public static final String PROJECTS_DIR = "projects";

    public ResourceFile {
        Objects.requireNonNull(project, "project");
        Objects.requireNonNull(moduleId, "moduleId");
        Objects.requireNonNull(typeId, "typeId");
        Objects.requireNonNull(dataKey, "dataKey");
        resourcePath = resourcePath == null ? "" : resourcePath;
    }

    /**
     * Parses a path relative to the gateway data directory, with {@code /} or {@code \} separators.
     * Returns null for anything that is not a data file of a project resource.
     */
    public static ResourceFile parseDataPath(String path) {
        if (path == null) {
            return null;
        }
        String[] parts = split(path);
        if (parts.length < 5 || !PROJECTS_DIR.equals(parts[0])) {
            return null;
        }
        return fromParts(parts[1], parts, 2);
    }

    /**
     * Parses a path relative to the project folder ({@code <moduleId>/<typeId>/.../<file>}).
     * Returns null when it has fewer than three segments.
     */
    public static ResourceFile parseProjectPath(String project, String path) {
        if (project == null || path == null) {
            return null;
        }
        return fromParts(project, split(path), 0);
    }

    private static ResourceFile fromParts(String project, String[] parts, int start) {
        if (parts.length - start < 3) {
            return null;
        }
        String moduleId = parts[start];
        String typeId = parts[start + 1];
        String dataKey = parts[parts.length - 1];
        StringBuilder path = new StringBuilder();
        for (int i = start + 2; i < parts.length - 1; i++) {
            if (path.length() > 0) {
                path.append('/');
            }
            path.append(parts[i]);
        }
        return new ResourceFile(project, moduleId, typeId, path.toString(), dataKey);
    }

    private static String[] split(String path) {
        String p = path.replace('\\', '/');
        while (p.startsWith("./")) {
            p = p.substring(2);
        }
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        return p.isEmpty() ? new String[0] : p.split("/+");
    }

    /** {@code <moduleId>/<typeId>/<resource path>/<dataKey>}, relative to the project folder. */
    public String projectPath() {
        StringBuilder b = new StringBuilder(moduleId).append('/').append(typeId).append('/');
        if (!resourcePath.isEmpty()) {
            b.append(resourcePath).append('/');
        }
        return b.append(dataKey).toString();
    }

    /** {@code projects/<project>/...}, relative to the gateway data directory. */
    public String dataPath() {
        return PROJECTS_DIR + "/" + project + "/" + projectPath();
    }

    /** The last segment of the resource path, or the type id for a singleton resource. */
    public String displayName() {
        if (resourcePath.isEmpty()) {
            return typeId;
        }
        int slash = resourcePath.lastIndexOf('/');
        return slash < 0 ? resourcePath : resourcePath.substring(slash + 1);
    }

    /** Whether a path segment can be used as is: no traversal, no separators, not empty. */
    public static boolean isSafeSegment(String segment) {
        return segment != null
                && !segment.isEmpty()
                && !segment.equals(".")
                && !segment.equals("..")
                && segment.indexOf('/') < 0
                && segment.indexOf('\\') < 0
                && segment.indexOf('\0') < 0;
    }

    /** Whether every segment is safe, so the file stays inside the project folder. */
    public boolean isSafe() {
        if (!isSafeSegment(project)
                || !isSafeSegment(moduleId)
                || !isSafeSegment(typeId)
                || !isSafeSegment(dataKey)) {
            return false;
        }
        if (resourcePath.isEmpty()) {
            return true;
        }
        for (String segment : resourcePath.split("/", -1)) {
            if (!isSafeSegment(segment)) {
                return false;
            }
        }
        return true;
    }
}
