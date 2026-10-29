package dev.bwdesigngroup.lint.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ResourceFileTest {

    @Test
    void parsesAViewFile() {
        ResourceFile f =
                ResourceFile.parseDataPath(
                        "projects/Plant/com.inductiveautomation.perspective/views/Line/Overview/view.json");

        assertEquals(
                new ResourceFile(
                        "Plant",
                        "com.inductiveautomation.perspective",
                        "views",
                        "Line/Overview",
                        "view.json"),
                f);
    }

    @Test
    void parsesASingletonResourceAtTheTypeRoot() {
        ResourceFile f =
                ResourceFile.parseDataPath(
                        "projects/Plant/com.inductiveautomation.perspective/page-config/config.json");

        assertEquals("", f.resourcePath());
        assertEquals("page-config", f.displayName());
    }

    @Test
    void acceptsBackslashesAndLeadingDotSlash() {
        ResourceFile f =
                ResourceFile.parseDataPath(
                        ".\\projects\\Plant\\ignition\\script-python\\general\\audit\\code.py");

        assertEquals("general/audit", f.resourcePath());
        assertEquals("code.py", f.dataKey());
    }

    @Test
    void rejectsFilesOutsideProjects() {
        assertNull(
                ResourceFile.parseDataPath("config/resources/core/ignition/tag-provider/x.json"));
        assertNull(ResourceFile.parseDataPath("projects/Plant/project.json"));
        assertNull(ResourceFile.parseDataPath(null));
    }

    @Test
    void projectAndDataPathsRoundTrip() {
        String path = "ignition/script-python/general/audit/code.py";

        ResourceFile f = ResourceFile.parseProjectPath("Plant", path);

        assertEquals(path, f.projectPath());
        assertEquals("projects/Plant/" + path, f.dataPath());
        assertEquals(f, ResourceFile.parseDataPath(f.dataPath()));
    }

    @Test
    void unsafeSegmentsAreRejected() {
        assertFalse(ResourceFile.parseProjectPath("Plant", "ignition/../../etc/passwd").isSafe());
        assertFalse(
                ResourceFile.parseProjectPath("..", "ignition/script-python/a/code.py").isSafe());
        assertTrue(
                ResourceFile.parseProjectPath("Plant", "ignition/script-python/a/code.py")
                        .isSafe());
    }
}
