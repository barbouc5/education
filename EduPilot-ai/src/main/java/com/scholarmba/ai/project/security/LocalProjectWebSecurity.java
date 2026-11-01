package com.scholarmba.ai.project.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.robot.preview.PreviewException;
import com.scholarmba.ai.robot.scenario.preparation.ScenarioPreparationController;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import java.util.Map;
import java.util.UUID;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;

@Configuration
public class LocalProjectWebSecurity implements WebMvcConfigurer {
    private final LocalProjectPermissionService permissions;
    private final ObjectMapper json;
    private final EduPilotSecurityContext context;
    @org.springframework.beans.factory.annotation.Autowired
    public LocalProjectWebSecurity(LocalProjectPermissionService permissions, ObjectMapper json, EduPilotSecurityContext context) {
        this.permissions = permissions; this.json = json; this.context = context;
    }
    public LocalProjectWebSecurity(LocalProjectPermissionService permissions, ObjectMapper json) {
        this.permissions = permissions; this.json = json; this.context = null;
    }
    @Override public void addInterceptors(InterceptorRegistry registry) { registry.addInterceptor(interceptor()); }
    public HandlerInterceptor interceptor() {
        return new HandlerInterceptor() {
            @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
                if (!permissions.enabled() && (context == null || !context.enforced())) return true;
                // Classify the server-resolved route, never a client-controlled suffix or path parameter.
                Object matched = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
                String path = matched == null ? request.getRequestURI() : matched.toString();
                if (!path.startsWith("/api/test-projects") && !path.startsWith("/api/robot-")) return true;
                try {
                    ScenarioPreparationController.rejectIdentityHeaders(request);
                    if (context != null && context.enforced()) {
                        context.actor(); // A technical admin header never substitutes for a user identity.
                        if (path.equals("/api/test-projects") && request.getMethod().equals("POST"))
                            context.requireProjectCreation();
                    }
                    // Runner-only IDs have no trustworthy persisted project association. Use the versioned API.
                    if ((request.getMethod().equals("GET") || request.getMethod().equals("HEAD"))
                            && path.startsWith("/api/robot-executions/"))
                        throw new PreviewException(409, "EXECUTION_PROJECT_CONTEXT_REQUIRED");
                    Object values = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
                    if (values instanceof Map<?, ?> variables && variables.get("projectId") != null) {
                        UUID project = UUID.fromString(variables.get("projectId").toString());
                        var permission = PROJECT_ACCESS;
                        if ("POST".equals(request.getMethod())) {
                            if (path.endsWith("/publish")) permission = PUBLISH_SCENARIO;
                            else if (path.endsWith("/executions") || path.endsWith("/replay")) permission = EXECUTE_SCENARIO;
                            else if (path.endsWith("/business-validation")) permission = VALIDATE_SCENARIO;
                            else if (path.endsWith("/robot-source")) permission = PREPARE_ROBOT_SOURCE;
                            else if (path.endsWith("/scenarios") || path.endsWith("/versions")) permission = CREATE_DRAFT;
                        }
                        if (context != null && context.enforced()) context.require(project, action(path, request));
                        else permissions.require(project, permission);
                    }
                    return true;
                } catch (PreviewException denied) {
                    response.setStatus(denied.status()); response.setContentType("application/json");
                    json.writeValue(response.getOutputStream(), Map.of("code", denied.code(), "message", denied.code()));
                    return false;
                }
            }
        };
    }

    /** Uses Spring's resolved route, not a suffix supplied in a UUID or query string. */
    private EduPilotSecurityContext.Action action(String path, HttpServletRequest request) {
        String method = request.getMethod();
        boolean read = java.util.Set.of("GET", "HEAD", "OPTIONS").contains(method);
        if (path.endsWith("/project-deletion-options")) return EduPilotSecurityContext.Action.PROJECT_MANAGE;
        if (path.endsWith("/deletion-eligibility")) {
            return switch (String.valueOf(request.getParameter("type"))) {
                case "PROJECT" -> EduPilotSecurityContext.Action.PROJECT_MANAGE;
                case "SCENARIO", "VERSION" -> EduPilotSecurityContext.Action.SCENARIO_DELETE;
                default -> EduPilotSecurityContext.Action.CATALOG_MANAGE;
            };
        }
        if (read) return EduPilotSecurityContext.Action.PROJECT_READ;
        if (path.contains("/robot-catalog")) return EduPilotSecurityContext.Action.CATALOG_MANAGE;
        if (path.endsWith("/business-validation")) return EduPilotSecurityContext.Action.SCENARIO_VALIDATE;
        if (path.endsWith("/robot-source")) return EduPilotSecurityContext.Action.SCENARIO_PREPARE;
        if (path.endsWith("/publish")) return EduPilotSecurityContext.Action.SCENARIO_PUBLISH;
        if (path.endsWith("/executions") || path.endsWith("/replay") || path.endsWith("/refresh"))
            return EduPilotSecurityContext.Action.TEST_EXECUTE;
        if (path.endsWith("/archive")) return EduPilotSecurityContext.Action.SCENARIO_ARCHIVE;
        if (path.endsWith("/scenario-finalization-drafts")) return EduPilotSecurityContext.Action.SCENARIO_CREATE;
        if (path.contains("/scenarios")) {
            if (method.equals("DELETE")) return EduPilotSecurityContext.Action.SCENARIO_DELETE;
            if (path.contains("/finalization")) return EduPilotSecurityContext.Action.SCENARIO_UPDATE;
            if (path.endsWith("/versions") || path.endsWith("/derive") || path.endsWith("/structured-edit")) return EduPilotSecurityContext.Action.SCENARIO_UPDATE;
            if (method.equals("POST")) return EduPilotSecurityContext.Action.SCENARIO_CREATE;
        }
        if (path.endsWith("/previews") || path.endsWith("/deterministic-previews") || path.endsWith("/analyze"))
            return EduPilotSecurityContext.Action.SCENARIO_CREATE;
        if (path.equals("/api/test-projects/{projectId}") || path.contains("/environments"))
            return EduPilotSecurityContext.Action.PROJECT_MANAGE;
        throw new PreviewException(403, "OPERATION_PERMISSION_UNDEFINED");
    }
}
