package dev.bwdesigngroup.lint.gateway.web;

import com.inductiveautomation.ignition.gateway.dataroutes.HttpMethod;
import com.inductiveautomation.ignition.gateway.dataroutes.PermissionType;
import com.inductiveautomation.ignition.gateway.dataroutes.RouteGroup;
import dev.bwdesigngroup.lint.common.model.ProjectFindings;
import dev.bwdesigngroup.lint.common.model.Wire;
import dev.bwdesigngroup.lint.gateway.LintService;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;

/**
 * REST under {@code /data/ignition-lint}, for scripts and CI that want the gateway's view of a
 * project:
 *
 * <ul>
 *   <li>{@code GET /status}: whether the gateway can run the linter, and which;
 *   <li>{@code GET /projects/:project/findings}: the saved findings of a project ({@code 404} for
 *       an unknown project).
 * </ul>
 *
 * Both need the gateway's read permission (an API token or a signed-in web session).
 */
public final class LintRoutes {
    private final LintService service;

    public LintRoutes(LintService service) {
        this.service = service;
    }

    public void mount(RouteGroup routes) {
        routes.newRoute("/status")
                .method(HttpMethod.GET)
                .type(RouteGroup.TYPE_JSON)
                .nocache()
                .requirePermission(PermissionType.READ)
                .handler(
                        (req, res) -> {
                            write(res, 200, Wire.PRETTY.toJson(service.status()));
                            return null;
                        })
                .mount();
        routes.newRoute("/projects/:project/findings")
                .method(HttpMethod.GET)
                .type(RouteGroup.TYPE_JSON)
                .nocache()
                .requirePermission(PermissionType.READ)
                .handler(
                        (req, res) -> {
                            ProjectFindings findings =
                                    service.projectFindings(req.getParameter("project"), -1, false);
                            // revision 0: the project name was rejected before linting
                            int status =
                                    findings.error() != null && findings.revision() == 0
                                            ? HttpServletResponse.SC_NOT_FOUND
                                            : HttpServletResponse.SC_OK;
                            write(res, status, Wire.PRETTY.toJson(findings));
                            return null;
                        })
                .mount();
    }

    private static void write(HttpServletResponse res, int status, String text) throws Exception {
        res.setStatus(status);
        res.setContentType(RouteGroup.TYPE_JSON);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.getWriter().write(text);
        res.getWriter().flush();
    }
}
