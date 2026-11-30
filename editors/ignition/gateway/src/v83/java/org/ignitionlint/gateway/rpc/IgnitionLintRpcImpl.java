package org.ignitionlint.gateway.rpc;

import java.util.List;
import org.ignitionlint.common.model.FixRequest;
import org.ignitionlint.common.model.FixResult;
import org.ignitionlint.common.model.LintRequest;
import org.ignitionlint.common.model.LintResult;
import org.ignitionlint.common.model.Wire;
import org.ignitionlint.common.rpc.IgnitionLintRpc;
import org.ignitionlint.gateway.LintService;

/**
 * The Designer's calls, answered by {@link LintService}. {@code implements IgnitionLintRpc} on this
 * class itself: the platform's RPC delegate reads only the interfaces declared on the
 * implementation class.
 */
public final class IgnitionLintRpcImpl implements IgnitionLintRpc {
    private final LintService service;

    public IgnitionLintRpcImpl(LintService service) {
        this.service = service;
    }

    @Override
    public String status() {
        return Wire.GSON.toJson(service.status());
    }

    @Override
    public String projectFindings(String project, long knownRevision, boolean force) {
        return Wire.GSON.toJson(service.projectFindings(project, knownRevision, force));
    }

    @Override
    public String lint(String requestJson) {
        LintRequest request;
        try {
            request = Wire.GSON.fromJson(requestJson, LintRequest.class);
        } catch (RuntimeException e) {
            return Wire.GSON.toJson(new LintResult(List.of(), "unreadable request"));
        }
        return Wire.GSON.toJson(service.lint(request));
    }

    @Override
    public String fix(String requestJson) {
        FixRequest request;
        try {
            request = Wire.GSON.fromJson(requestJson, FixRequest.class);
        } catch (RuntimeException e) {
            return Wire.GSON.toJson(new FixResult(null, 0, "unreadable request"));
        }
        return Wire.GSON.toJson(service.fix(request));
    }

    @Override
    public String ruleDocs(String code) {
        return service.ruleDocs(code);
    }
}
