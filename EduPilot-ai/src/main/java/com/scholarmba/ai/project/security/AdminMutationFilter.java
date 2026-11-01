package com.scholarmba.ai.project.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import java.util.Arrays;

@Component
public class AdminMutationFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-EduPilot-Admin-Token";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private final String adminToken;
    private final boolean localPreviewDraftEnabled;
    private final boolean localProjectGrantsEnabled;
    private final boolean localCatalogPreparationEnabled;
    private final LocalOperationAuthorization localOperations;

    private final EduPilotSecurityContext context;
    public AdminMutationFilter(String adminToken, Environment environment, LocalOperationAuthorization localOperations) {
        this(adminToken, environment, localOperations, null);
    }
    @Autowired
    public AdminMutationFilter(@Value("${edupilot.admin-token:}") String adminToken, Environment environment,
                               LocalOperationAuthorization localOperations, EduPilotSecurityContext context) {
        this.context = context;
        this.adminToken = adminToken;
        this.localOperations = localOperations;
        this.localProjectGrantsEnabled = environment.getProperty(LocalDraftSecurity.CREATOR_GRANTS, Boolean.class, false);
        Set<String> profiles = Set.copyOf(Arrays.asList(environment.getActiveProfiles()));
        this.localPreviewDraftEnabled = environment.getProperty("edupilot.security.local-mock.enabled", Boolean.class, false)
                && profiles.contains("local") && Set.of("local", "test").containsAll(profiles);
        this.localCatalogPreparationEnabled = environment.getProperty("edupilot.local.catalog-preparation.enabled", Boolean.class, false)
                && profiles.contains("local") && Set.of("local", "test").containsAll(profiles);
    }

    public AdminMutationFilter(String adminToken, Environment environment) { this(adminToken, environment, null); }

    /** Kept for isolated filter tests and callers that do not opt into local preview/DRAFT access. */
    public AdminMutationFilter(String adminToken) {
        this.adminToken = adminToken;
        this.localProjectGrantsEnabled = false;
        this.localPreviewDraftEnabled = false;
        this.localCatalogPreparationEnabled = false;
        this.localOperations = null;
        this.context = null;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (isProjectDeletionCheck(request)) return false;
        boolean legacyWrite = localProjectGrantsEnabled && "POST".equals(request.getMethod())
                && Set.of("/api/robot-scenarios/generate", "/api/robot-executions").contains(requestPath(request));
        return (!requestPath(request).startsWith("/api/test-projects") && !legacyWrite)
                || (SAFE_METHODS.contains(request.getMethod()) && !isProjectDeletionCheck(request));
    }

    // A red project trash icon must reflect both project access and the existing admin check.
    // No exemption for other GET endpoints is changed.
    private boolean isProjectDeletionCheck(HttpServletRequest request) {
        return Set.of("GET", "HEAD").contains(request.getMethod())
                && new org.springframework.web.util.UrlPathHelper().getPathWithinApplication(request).matches(
                "^/api/test-projects/[^/]+/(?:project-deletion-options|deletion-eligibility)/?$");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        try {
            if (context != null && context.shared()) {
                context.actor();
                // Project/action checks are performed on the resolved MVC route by the interceptor.
                filterChain.doFilter(request, response);
                return;
            }
            if (localOperations != null) {
                localOperations.checkBrowser(request);
                if (localOperations.authorize(request)) {
                    filterChain.doFilter(request, response);
                    return;
                }
            }
        } catch (com.scholarmba.ai.robot.preview.PreviewException denied) {
            reject(response, denied.status(), denied.code());
            return;
        }
        if ((localPreviewDraftEnabled && (isLocalPreviewOrDraftPost(request) || isLocalBusinessValidationPost(request)))
                || (localCatalogPreparationEnabled && isLocalCatalogPreparationPost(request))) {
            filterChain.doFilter(request, response);
            return;
        }
        if (adminToken.isBlank()) {
            reject(response, HttpServletResponse.SC_SERVICE_UNAVAILABLE, "ADMIN_API_DISABLED");
            return;
        }
        String supplied = request.getHeader(HEADER);
        if (supplied == null || !MessageDigest.isEqual(
                adminToken.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8))) {
            reject(response, HttpServletResponse.SC_UNAUTHORIZED, "ADMIN_TOKEN_INVALID");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private boolean isLocalPreviewOrDraftPost(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod())) return false;
        String uri = requestPath(request);
        return uri.matches("^/api/test-projects/[0-9a-fA-F-]{36}/(?:test-specifications/previews|scenarios/from-preview|deterministic-previews|scenarios/from-deterministic-preview)$")
                || uri.matches("^/api/test-projects/[0-9a-fA-F-]{36}/scenarios/[0-9a-fA-F-]{36}/versions/from-deterministic-preview$");
    }

    private boolean isLocalBusinessValidationPost(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod())) return false;
        return requestPath(request).matches(
                "^/api/test-projects/[0-9a-fA-F-]{36}/scenarios/[0-9a-fA-F-]{36}/versions/[0-9a-fA-F-]{36}/business-validation$");
    }

    private boolean isLocalCatalogPreparationPost(HttpServletRequest request) {
        if (!"POST".equals(request.getMethod())) return false;
        return requestPath(request).matches(
                "^/api/test-projects/[0-9a-fA-F-]{36}/robot-catalog/prepare-local$");
    }

    private String requestPath(HttpServletRequest request) {
        return localProjectGrantsEnabled
                ? new org.springframework.web.util.UrlPathHelper().getPathWithinApplication(request)
                : request.getRequestURI();
    }

    private void reject(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"code\":\"" + code + "\",\"message\":\"Acces administrateur refuse\"}");
    }
}
