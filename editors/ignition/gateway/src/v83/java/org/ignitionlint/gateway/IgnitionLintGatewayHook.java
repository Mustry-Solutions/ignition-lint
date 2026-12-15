package org.ignitionlint.gateway;

import com.inductiveautomation.ignition.common.BundleUtil;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.licensing.LicenseState;
import com.inductiveautomation.ignition.common.model.ApplicationScope;
import com.inductiveautomation.ignition.common.model.Version;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceCollectionChangeEvent;
import com.inductiveautomation.ignition.common.resourcecollection.ResourceCollectionListener;
import com.inductiveautomation.ignition.common.rpc.PushNotificationSerializer;
import com.inductiveautomation.ignition.gateway.dataroutes.RouteGroup;
import com.inductiveautomation.ignition.gateway.model.AbstractGatewayModuleHook;
import com.inductiveautomation.ignition.gateway.model.GatewayContext;
import com.inductiveautomation.ignition.gateway.rpc.GatewayRpcImplementation;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import org.ignitionlint.common.IgnitionLintConstants;
import org.ignitionlint.common.model.LinterStatus;
import org.ignitionlint.common.rpc.IgnitionLintRpc;
import org.ignitionlint.gateway.linter.Linter;
import org.ignitionlint.gateway.linter.LinterInstaller;
import org.ignitionlint.gateway.linter.LinterProcess;
import org.ignitionlint.gateway.linter.LinterUnavailableException;
import org.ignitionlint.gateway.linter.Platform;
import org.ignitionlint.gateway.rpc.IgnitionLintRpcImpl;
import org.ignitionlint.gateway.web.LintRoutes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Gateway hook: unpacks the linter, lints projects on request and when they change, and answers the
 * Designer (RPC and push) and REST clients.
 */
public class IgnitionLintGatewayHook extends AbstractGatewayModuleHook {
    private static final Logger logger =
            LoggerFactory.getLogger(IgnitionLintConstants.LOGGER_PREFIX + ".Gateway");

    private GatewayContext context;
    private ScheduledExecutorService scheduler;
    private LintService service;
    private IgnitionLintRpcImpl rpc;
    private ResourceCollectionListener projectListener;

    @Override
    public void setup(GatewayContext context) {
        this.context = context;
        Path dataDir = context.getSystemManager().getDataDir().toPath().toAbsolutePath();
        Path moduleDir =
                context.getSystemManager().getModuleTransientDir(IgnitionLintConstants.MODULE_ID);
        scheduler =
                Executors.newScheduledThreadPool(
                        1,
                        r -> {
                            Thread t = new Thread(r, "IgnitionLint-recheck");
                            t.setDaemon(true);
                            return t;
                        });
        Linter linter = null;
        LinterStatus status;
        String moduleVersion = moduleVersion(context);
        try {
            LinterInstaller.Installed installed =
                    LinterInstaller.install(
                            moduleDir.resolve("bin"),
                            System.getProperty(IgnitionLintConstants.BINARY_PROPERTY),
                            Platform.current());
            Path cacheDir = moduleDir.resolve("cache");
            Files.createDirectories(cacheDir);
            String target = gatewayTarget();
            LinterProcess process =
                    new LinterProcess(
                            installed.executable(),
                            dataDir,
                            Math.max(1, Runtime.getRuntime().availableProcessors() / 2),
                            target);
            String version = version(process);
            linter = process;
            status = new LinterStatus(true, version, installed.platform(), moduleVersion, null);
            logger.info(
                    "Linting with {} ({}) at {}, default Ignition target {}",
                    version,
                    installed.platform(),
                    installed.executable(),
                    target);
        } catch (LinterUnavailableException | IOException e) {
            status = new LinterStatus(false, null, null, moduleVersion, e.getMessage());
            logger.warn("The linter is not available on this gateway: {}", e.getMessage());
        }
        service =
                new LintService(
                        dataDir, moduleDir.resolve("cache"), linter, status, this::push, scheduler);
        rpc = new IgnitionLintRpcImpl(service);
    }

    @Override
    public void startup(LicenseState activationState) {
        projectListener =
                new ResourceCollectionListener() {
                    @Override
                    public void collectionAdded(ResourceCollectionChangeEvent event) {
                        service.projectChanged(event.getName());
                    }

                    @Override
                    public void collectionDeleted(ResourceCollectionChangeEvent event) {
                        service.projectRemoved(event.getName());
                    }

                    @Override
                    public void collectionUpdated(ResourceCollectionChangeEvent event) {
                        service.projectChanged(event.getName());
                    }
                };
        context.getProjectManager().addListener(projectListener);
        service.watchConfiguration();
        logger.info("Ignition Lint gateway hook started");
    }

    @Override
    public void shutdown() {
        if (projectListener != null) {
            context.getProjectManager().removeListener(projectListener);
            projectListener = null;
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
        logger.info("Ignition Lint gateway hook stopped");
    }

    /** Every Designer gets it; each one ignores the projects it does not have open. */
    private void push(String project, long revision) throws Exception {
        JsonObject payload = new JsonObject();
        payload.addProperty("project", project);
        payload.addProperty("revision", revision);
        context.getGatewaySessionManager()
                .sendNotification(
                        ApplicationScope.DESIGNER,
                        IgnitionLintConstants.MODULE_ID,
                        IgnitionLintConstants.PUSH_FINDINGS_CHANGED,
                        payload.toString(),
                        PushNotificationSerializer.asString());
    }

    private static String version(Linter linter) throws IOException {
        try {
            Linter.Result run = linter.run(List.of("--version"), null, Duration.ofSeconds(20));
            String out = new String(run.stdout(), StandardCharsets.UTF_8).strip();
            if (run.exitCode() != 0 || out.isEmpty()) {
                throw new IOException(
                        "the linter does not run here: "
                                + (run.stderr().isBlank()
                                        ? "exit " + run.exitCode()
                                        : run.stderr().strip()));
            }
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
    }

    private static String gatewayTarget() {
        try {
            Version version = BundleUtil.get().getPlatformVersion();
            if (version != null && version.exists() && !version.isDev() && !version.isSnapshot()) {
                // Drops the build number but retains prerelease qualifiers such as -beta3.
                return version.getBasicString();
            }
        } catch (RuntimeException e) {
            logger.warn("Cannot read the gateway version, using the module's Ignition line", e);
        }
        return LinterInstaller.bundledTarget();
    }

    private static String moduleVersion(GatewayContext context) {
        try {
            return context.getModuleManager()
                    .getModule(IgnitionLintConstants.MODULE_ID)
                    .getInfo()
                    .getVersion()
                    .toString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public Optional<GatewayRpcImplementation> getRpcImplementation() {
        return Optional.of(GatewayRpcImplementation.of(IgnitionLintRpc.SERIALIZER, rpc));
    }

    @Override
    public Optional<String> getMountPathAlias() {
        return Optional.of(IgnitionLintConstants.MOUNT_PATH_ALIAS);
    }

    @Override
    public void mountRouteHandlers(RouteGroup routes) {
        new LintRoutes(service).mount(routes);
    }

    @Override
    public boolean isFreeModule() {
        return true;
    }

    @Override
    public boolean isMakerEditionCompatible() {
        return true;
    }
}
