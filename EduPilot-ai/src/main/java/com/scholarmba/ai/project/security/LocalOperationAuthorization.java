package com.scholarmba.ai.project.security;

import com.scholarmba.ai.robot.preview.PreviewException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission.*;

/** Explicit local workstation policy. Never supplies a global administrative credential. */
@Component
public class LocalOperationAuthorization {
    private static final String UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
    private static final Pattern PROJECT = Pattern.compile("^/api/test-projects/(" + UUID_PATTERN + ")(.*)$");
    private final LocalDraftSecurity security;
    private final Set<String> operations;
    private final Set<String> origins;

    public LocalOperationAuthorization(Environment env, LocalDraftSecurity security) {
        this.security = security;
        operations = values(env, "edupilot.security.local-operations", "");
        origins = values(env, "edupilot.security.local-origins", "http://127.0.0.1:14300,http://localhost:14300");
        if (!operations.isEmpty()) {
            Set<String> profiles = Set.of(env.getActiveProfiles());
            if (!profiles.contains("local") || !Set.of("local", "test").containsAll(profiles)
                    || !env.getProperty("edupilot.security.local-mock.enabled", Boolean.class, false)
                    || !security.creatorGrantsEnabled())
                throw new IllegalStateException("LOCAL_OPERATIONS_REQUIRE_EXPLICIT_LOCAL_SECURITY");
            if (!Set.of("MANAGE_PROJECT", "DELETE_DRAFT", "ARCHIVE_SCENARIO", "PREPARE_ROBOT_SOURCE",
                    "PUBLISH_SCENARIO", "EXECUTE_SCENARIO", "MANAGE_CATALOG").containsAll(operations))
                throw new IllegalStateException("LOCAL_OPERATION_UNKNOWN");
        }
    }

    public boolean active() { return !operations.isEmpty(); }
    public boolean allows(String operation) { return operations.contains(operation); }
    public boolean canCreateProject() {
        return operations.contains("MANAGE_PROJECT") && security.creatorGrantsEnabled()
                && security.creatorPermissions().contains(CREATE_DRAFT);
    }

    public void checkBrowser(HttpServletRequest request) {
        if (operations.isEmpty()) return;
        String origin = request.getHeader("Origin");
        if ((origin != null && !origins.contains(origin)) || "cross-site".equals(request.getHeader("Sec-Fetch-Site")))
            throw new PreviewException(403, "LOCAL_REQUEST_ORIGIN_DENIED");
    }

    public boolean authorize(HttpServletRequest request) {
        if (operations.isEmpty()) return false;
        String path = new org.springframework.web.util.UrlPathHelper().getPathWithinApplication(request);
        String method = request.getMethod();
        if (path.equals("/api/test-projects") && method.equals("POST") && operations.contains("MANAGE_PROJECT")) {
            security.currentActor();
            if (!security.creatorPermissions().contains(CREATE_DRAFT)) throw new PreviewException(403, "PROJECT_PERMISSION_DENIED");
            return true;
        }
        var match = PROJECT.matcher(path);
        if (!match.matches()) return false;
        UUID project = UUID.fromString(match.group(1));
        String suffix = match.group(2);
        String operation = null;
        var permission = PROJECT_ACCESS;
        String scenario = "/scenarios/" + UUID_PATTERN;
        String version = scenario + "/versions/" + UUID_PATTERN;
        if (method.equals("DELETE") && suffix.isEmpty()
                || Set.of("GET", "HEAD").contains(method) && suffix.equals("/project-deletion-options")) {
            operation = "MANAGE_PROJECT"; permission = CREATE_DRAFT;
        } else if (method.equals("PUT") && (suffix.isEmpty() || suffix.matches("/environments/" + UUID_PATTERN))
                || method.equals("POST") && suffix.equals("/environments")) operation = "MANAGE_PROJECT";
        else if (method.equals("POST") && (suffix.equals("/scenarios") || suffix.equals("/scenario-finalization-drafts") || suffix.matches(scenario + "/versions"))) {
            operation = "MANAGE_PROJECT"; permission = CREATE_DRAFT;
        } else if (method.equals("POST") && (suffix.matches(version + "/derive") || suffix.matches(version + "/finalization/(?:proposals|preview-proposals|accept|compile)"))
                || method.equals("PUT") && (suffix.matches(version + "/structured-edit") || suffix.matches(version + "/finalization"))) {
            operation = "MANAGE_PROJECT"; permission = CREATE_DRAFT;
        } else if (method.equals("DELETE") && (suffix.matches(scenario) || suffix.matches(version))
                || Set.of("GET", "HEAD").contains(method) && suffix.equals("/deletion-eligibility")
                    && Set.of("SCENARIO", "VERSION").contains(String.valueOf(request.getParameter("type")))) {
            operation = "DELETE_DRAFT"; permission = CREATE_DRAFT;
        } else if (method.equals("POST") && suffix.matches(scenario + "/archive")) {
            operation = "ARCHIVE_SCENARIO"; permission = CREATE_DRAFT;
        } else if (method.equals("POST") && suffix.matches(version + "/robot-source")) {
            operation = "PREPARE_ROBOT_SOURCE"; permission = PREPARE_ROBOT_SOURCE;
        } else if (method.equals("POST") && suffix.matches(version + "/publish")) {
            operation = "PUBLISH_SCENARIO"; permission = PUBLISH_SCENARIO;
        } else if (method.equals("POST") && (suffix.matches(version + "/executions")
                || suffix.matches("/robot-executions/" + UUID_PATTERN + "/(?:replay|refresh)"))) {
            operation = "EXECUTE_SCENARIO"; permission = EXECUTE_SCENARIO;
        }
        if (operation == null && suffix.startsWith("/robot-catalog/") && !Set.of("GET", "HEAD", "OPTIONS").contains(method)) {
            operation = "MANAGE_CATALOG";
        }
        if (operation == null && suffix.equals("/deletion-eligibility") && Set.of("GET", "HEAD").contains(method)
                && Set.of("KEYWORD", "ARGUMENT", "CATALOG").contains(String.valueOf(request.getParameter("type"))))
            operation = "MANAGE_CATALOG";
        if (operation == null || !operations.contains(operation)) return false;
        var actor = security.currentActor();
        security.require(actor, project, PROJECT_ACCESS);
        security.require(actor, project, permission);
        return true;
    }

    private static Set<String> values(Environment env, String key, String fallback) {
        return Arrays.stream(env.getProperty(key, fallback).split(",")).map(String::trim)
                .filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }
}
