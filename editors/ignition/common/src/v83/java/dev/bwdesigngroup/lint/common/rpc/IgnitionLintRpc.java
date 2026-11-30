package dev.bwdesigngroup.lint.common.rpc;

import com.inductiveautomation.ignition.common.rpc.RpcInterface;
import com.inductiveautomation.ignition.common.rpc.RpcSerializer;
import com.inductiveautomation.ignition.common.rpc.proto.ProtoRpcSerializer;
import dev.bwdesigngroup.lint.common.IgnitionLintConstants;

/**
 * Designer to gateway calls (8.3 RPC). Arguments and results are JSON strings of the records in
 * {@code dev.bwdesigngroup.lint.common.model}, encoded with {@link
 * dev.bwdesigngroup.lint.common.model.Wire#GSON}, so the serializer does not depend on module class
 * loaders. Method names are unique (no overloads).
 */
@RpcInterface(packageId = IgnitionLintConstants.RPC_PACKAGE_ID)
public interface IgnitionLintRpc {
    RpcSerializer SERIALIZER = ProtoRpcSerializer.newBuilder().build();

    /**
     * @return LinterStatus JSON
     */
    String status();

    /**
     * The findings of a project as saved, linting it first when nothing current is cached.
     *
     * @param knownRevision the revision the caller holds; when it is still current the result
     *     carries no findings and the same revision
     * @param force lint the project again even when the cached findings are current
     * @return ProjectFindings JSON
     */
    String projectFindings(String project, long knownRevision, boolean force);

    /**
     * @param requestJson LintRequest JSON. @return LintResult JSON
     */
    String lint(String requestJson);

    /**
     * @param requestJson FixRequest JSON. @return FixResult JSON
     */
    String fix(String requestJson);

    /**
     * @return the rule's documentation as Markdown, or null for an unknown rule
     */
    String ruleDocs(String code);
}
