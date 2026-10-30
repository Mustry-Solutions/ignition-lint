package dev.bwdesigngroup.lint.designer;

import com.inductiveautomation.ignition.client.gateway_interface.AbstractPushNotificationListener;
import com.inductiveautomation.ignition.client.gateway_interface.GatewayConnection;
import com.inductiveautomation.ignition.client.gateway_interface.GatewayConnectionManager;
import com.inductiveautomation.ignition.common.rpc.PushNotificationDeserializer;
import dev.bwdesigngroup.lint.common.IgnitionLintConstants;
import dev.bwdesigngroup.lint.common.rpc.IgnitionLintRpc;
import java.util.function.Consumer;
import java.util.function.Function;

/** {@link LintGateway} on the 8.3 client API: typed RPC and string push notifications. */
final class RpcGateway83 implements LintGateway {
    /** Longer than the gateway's own limit on a project check (3 minutes). */
    private static final int TIMEOUT_MS = 240_000;

    private Listener listener;

    private IgnitionLintRpc rpc() {
        return GatewayConnection.getRpcInterface(
                IgnitionLintRpc.SERIALIZER,
                IgnitionLintConstants.MODULE_ID,
                IgnitionLintRpc.class,
                TIMEOUT_MS);
    }

    @Override
    public String status() {
        return rpc().status();
    }

    @Override
    public String projectFindings(String project, long knownRevision, boolean force) {
        return rpc().projectFindings(project, knownRevision, force);
    }

    @Override
    public String lint(String requestJson) {
        return rpc().lint(requestJson);
    }

    @Override
    public String fix(String requestJson) {
        return rpc().fix(requestJson);
    }

    @Override
    public String ruleDocs(String code) {
        return rpc().ruleDocs(code);
    }

    @Override
    public void subscribe(Consumer<String> onJson) {
        listener = new Listener(onJson);
        GatewayConnectionManager.getInstance()
                .addPushNotificationListener(
                        listener, PushNotificationDeserializer.fromString(Function.identity()));
    }

    @Override
    public void unsubscribe() {
        if (listener != null) {
            GatewayConnectionManager.getInstance().removePushNotificationListener(listener);
            listener = null;
        }
    }

    /** The module's findings-changed messages, dispatched on the EDT by the platform. */
    private static final class Listener extends AbstractPushNotificationListener<String> {
        private final Consumer<String> onJson;

        Listener(Consumer<String> onJson) {
            super(IgnitionLintConstants.MODULE_ID, IgnitionLintConstants.PUSH_FINDINGS_CHANGED);
            this.onJson = onJson;
        }

        @Override
        protected void receive(String json) {
            onJson.accept(json);
        }
    }
}
