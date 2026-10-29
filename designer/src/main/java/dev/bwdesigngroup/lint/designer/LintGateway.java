package dev.bwdesigngroup.lint.designer;

import java.util.function.Consumer;

/**
 * The gateway calls the Designer makes, as JSON strings of the common model. The 8.3 hook backs it
 * with the module's RPC interface and push notifications.
 */
public interface LintGateway {
    String status() throws Exception;

    /**
     * @param force lint the project again even when the gateway holds current findings
     */
    String projectFindings(String project, long knownRevision, boolean force) throws Exception;

    String lint(String requestJson) throws Exception;

    String fix(String requestJson) throws Exception;

    String ruleDocs(String code) throws Exception;

    /** Calls {@code onJson} (on the EDT) with every findings-changed notification. */
    void subscribe(Consumer<String> onJson);

    void unsubscribe();
}
