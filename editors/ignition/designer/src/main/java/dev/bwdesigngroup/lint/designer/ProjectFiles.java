package dev.bwdesigngroup.lint.designer;

import com.inductiveautomation.ignition.common.StringPath;
import com.inductiveautomation.ignition.common.resourcecollection.ChangeOperation;
import com.inductiveautomation.ignition.common.resourcecollection.Resource;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceId;
import com.inductiveautomation.ignition.common.resourcecollection.ResourcePath;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceType;
import com.inductiveautomation.ignition.designer.model.DesignerContext;
import com.inductiveautomation.ignition.designer.project.DesignableProject;
import dev.bwdesigngroup.lint.common.ResourceFile;
import dev.bwdesigngroup.lint.common.model.Finding;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The Designer's resources as the files the linter reads: a data file of a resource is {@code
 * <moduleId>/<typeId>/<path>/<dataKey>} inside the project folder.
 */
public final class ProjectFiles {
    private final DesignerContext context;

    public ProjectFiles(DesignerContext context) {
        this.context = context;
    }

    public String projectName() {
        return context.getProjectName();
    }

    private DesignableProject project() {
        return context.getProject();
    }

    /** Whether the linter reads a data file of this name. */
    static boolean isLinted(String dataKey) {
        String key = dataKey.toLowerCase(Locale.ROOT);
        return key.endsWith(".py") || key.endsWith(".json");
    }

    /** The resource a finding is in, or null for findings outside project resources. */
    public static ResourcePath resourcePath(Finding f) {
        if (!f.isProjectResource()) {
            return null;
        }
        return resourcePath(f.moduleId(), f.typeId(), f.resourcePath());
    }

    public static ResourcePath resourcePath(ResourceFile file) {
        return resourcePath(file.moduleId(), file.typeId(), file.resourcePath());
    }

    static ResourcePath resourcePath(String moduleId, String typeId, String path) {
        ResourceType type = new ResourceType(moduleId, typeId);
        return path == null || path.isEmpty()
                ? type.rootPath()
                : new ResourcePath(type, StringPath.parse(path));
    }

    /** The file of a resource's data key. */
    public ResourceFile file(ResourcePath path, String dataKey) {
        return new ResourceFile(
                projectName(),
                path.getModuleId(),
                path.getType(),
                path.getFolderPath() == null ? "" : path.getFolderPath(),
                dataKey);
    }

    /** The linted files of a resource, from its data keys. */
    public List<ResourceFile> files(ResourcePath path) {
        Optional<Resource> resource = project().getResource(path);
        if (resource.isEmpty()) {
            return List.of();
        }
        return resource.get().getDataKeys().stream()
                .filter(ProjectFiles::isLinted)
                .map(key -> file(path, key))
                .toList();
    }

    /** The text of a data file as the project holds it (committed edits included). */
    public Optional<String> committedText(ResourceFile file) {
        return project()
                .getResource(resourcePath(file))
                .flatMap(r -> r.getData(file.dataKey()))
                .map(bytes -> new String(bytes.getBytes(), StandardCharsets.UTF_8));
    }

    /** Whether the resource of a file exists in the Designer's project and is defined here. */
    public boolean isLocal(ResourceFile file) {
        ResourcePath path = resourcePath(file);
        return project().getResource(path).isPresent() && project().isLocal(path);
    }

    /**
     * The texts of the linted files of every resource with unsaved changes, by project path, and
     * the project paths of resources deleted since the last save.
     */
    public Unsaved unsaved() {
        Map<String, String> texts = new HashMap<>();
        Set<String> deleted = new HashSet<>();
        String name = projectName();
        for (ChangeOperation op : project().getChanges()) {
            ResourceId id = ChangeOperation.getResourceIdFromChange(op);
            if (id == null || !name.equals(id.getResourceCollectionName())) {
                continue;
            }
            Resource resource = ChangeOperation.getResourceFromChange(op);
            ResourcePath path = id.getResourcePath();
            if (resource == null || op.getOperationType() == ChangeOperation.OperationType.DELETE) {
                deleted.add(deletedPrefix(path));
                continue;
            }
            for (String key : resource.getDataKeys()) {
                if (!isLinted(key)) {
                    continue;
                }
                resource.getData(key)
                        .ifPresent(
                                bytes ->
                                        texts.put(
                                                file(path, key).projectPath(),
                                                new String(
                                                        bytes.getBytes(), StandardCharsets.UTF_8)));
            }
        }
        return new Unsaved(texts, deleted);
    }

    /** {@code <moduleId>/<typeId>/<path>/}: every data file of a deleted resource starts so. */
    private String deletedPrefix(ResourcePath path) {
        String folder = path.getFolderPath() == null ? "" : path.getFolderPath();
        String base = path.getModuleId() + "/" + path.getType() + "/";
        return folder.isEmpty() ? base : base + folder + "/";
    }

    /**
     * Unsaved texts by project path, and prefixes of deleted resources (a file is gone when its
     * path starts with one of them and it has no unsaved text).
     */
    public record Unsaved(Map<String, String> texts, Set<String> deletedPrefixes) {
        public boolean isDeleted(String file) {
            if (texts.containsKey(file)) {
                return false;
            }
            for (String prefix : deletedPrefixes) {
                if (file.startsWith(prefix) && file.indexOf('/', prefix.length()) < 0) {
                    return true;
                }
            }
            return false;
        }
    }

    /** Writes a data file's new text into the project as an unsaved change. */
    public void write(ResourceFile file, String text) throws Exception {
        project()
                .modifyResource(
                        resourcePath(file),
                        builder ->
                                builder.putData(
                                        file.dataKey(), text.getBytes(StandardCharsets.UTF_8)));
    }
}
