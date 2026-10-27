package com.scholarmba.ai.project.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class AdminMutationFilterTest {
    private static final String PROJECT_PATH = "/api/test-projects/00000000-0000-0000-0000-000000000001";
    private static final String BUSINESS_PATH = PROJECT_PATH
            + "/scenarios/00000000-0000-0000-0000-000000000002/versions/00000000-0000-0000-0000-000000000003/business-validation";

    @ParameterizedTest
    @CsvSource({"local", "'local,test'"})
    void deterministicPostsNeedNoAdminTokenWithExplicitLocalMock(String profiles) throws Exception {
        var environment = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", "true");
        environment.setActiveProfiles(profiles.split(","));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("", environment)).build();
        for (String route : new String[] {"/deterministic-previews", "/scenarios/from-deterministic-preview"}) {
            mvc.perform(post(PROJECT_PATH + route)).andExpect(status().isOk());
            mvc.perform(put(PROJECT_PATH + route)).andExpect(status().isServiceUnavailable());
            mvc.perform(patch(PROJECT_PATH + route)).andExpect(status().isServiceUnavailable());
            mvc.perform(delete(PROJECT_PATH + route)).andExpect(status().isServiceUnavailable());
            mvc.perform(post(PROJECT_PATH + route + "/publish")).andExpect(status().isServiceUnavailable());
            mvc.perform(post("/api/test-projects/not-a-project" + route)).andExpect(status().isServiceUnavailable());
        }
    }

    @ParameterizedTest
    @CsvSource({"false,local", "true,test", "true,staging", "true,'local,production'", "true,''"})
    void deterministicPostsRemainProtectedOutsideAllowedLocalMock(String enabled, String profiles) throws Exception {
        var environment = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", enabled);
        if (!profiles.isEmpty()) environment.setActiveProfiles(profiles.split(","));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("configured-test-token", environment)).build();
        for (String route : new String[] {"/deterministic-previews", "/scenarios/from-deterministic-preview"}) {
            mvc.perform(post(PROJECT_PATH + route)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("ADMIN_TOKEN_INVALID"));
        }
        mvc.perform(post(BUSINESS_PATH)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ADMIN_TOKEN_INVALID"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/scenarios/00000000-0000-0000-0000-000000000002/versions/00000000-0000-0000-0000-000000000003/robot-source",
            "/scenarios/00000000-0000-0000-0000-000000000002/versions/00000000-0000-0000-0000-000000000003/publish",
            "/scenarios/00000000-0000-0000-0000-000000000002/versions/00000000-0000-0000-0000-000000000003/executions",
            "/robot-executions/00000000-0000-0000-0000-000000000004/replay",
            "/robot-catalog/validate", "/robot-catalog/activate", "/robot-catalog/deactivate",
            "/robot-catalog/certify", "/robot-catalog/physical-proof", "/robot-catalog/prepare-local"
    })
    void localDesignBypassNeverExemptsSensitivePosts(String route) throws Exception {
        var environment = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", "true");
        environment.setActiveProfiles("local");
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("configured-test-token", environment)).build();
        mvc.perform(post(PROJECT_PATH + route)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("ADMIN_TOKEN_INVALID"));
    }

    @Test
    void leavesReadsOpenAndProtectsWrites() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("secret-token"))
                .build();

        mvc.perform(get("/api/test-projects")).andExpect(status().isOk());
        mvc.perform(post("/api/test-projects")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/test-projects").header(AdminMutationFilter.HEADER, "secret-token"))
                .andExpect(status().isOk());
        for (var request : new org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder[] {
                put("/api/test-projects/project/robot-catalog/profile"),
                patch("/api/test-projects/project/robot-catalog/keywords/id/status"),
                delete("/api/test-projects/project/robot-catalog/keywords/id")
        }) {
            mvc.perform(request).andExpect(status().isUnauthorized());
            mvc.perform(request.header(AdminMutationFilter.HEADER, "secret-token")).andExpect(status().isOk());
        }
    }

    @Test
    void closesWritesWhenNoTokenIsConfigured() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter(""))
                .build();
        mvc.perform(post("/api/test-projects")).andExpect(status().isServiceUnavailable());
    }

    @Test
    void localMockOnlyBypassesPreviewAndDraftPosts() throws Exception {
        var environment = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", "true");
        environment.setActiveProfiles("local");
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("", environment)).build();
        String project = "00000000-0000-0000-0000-000000000001";
        mvc.perform(post("/api/test-projects/" + project + "/test-specifications/previews"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/test-projects/" + project + "/scenarios/from-preview"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/test-projects/" + project + "/scenarios/other"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(put("/api/test-projects/" + project + "/test-specifications/previews"))
                .andExpect(status().isServiceUnavailable());
        mvc.perform(post("/api/test-projects/not-a-project/test-specifications/previews"))
                .andExpect(status().isServiceUnavailable());
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "local,test"})
    void localMockBypassesAdminTokenOnlyForExactBusinessValidationPost(String profiles) throws Exception {
        var environment = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", "true");
        environment.setActiveProfiles(profiles.split(","));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("configured-test-token", environment)).build();

        mvc.perform(post(BUSINESS_PATH)).andExpect(status().isOk());
        mvc.perform(put(BUSINESS_PATH)).andExpect(status().isUnauthorized());
        mvc.perform(patch(BUSINESS_PATH)).andExpect(status().isUnauthorized());
        mvc.perform(delete(BUSINESS_PATH)).andExpect(status().isUnauthorized());
        for (String path : new String[] {BUSINESS_PATH + "/", BUSINESS_PATH + "/content",
                BUSINESS_PATH + "/publish", BUSINESS_PATH.replace("/business-validation", "/business-validation-other"),
                BUSINESS_PATH.replace("00000000-0000-0000-0000-000000000001", "invalid"),
                BUSINESS_PATH.replace("00000000-0000-0000-0000-000000000002", "invalid"),
                BUSINESS_PATH.replace("00000000-0000-0000-0000-000000000003", "invalid")}) {
            mvc.perform(post(path)).andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.code").value("ADMIN_TOKEN_INVALID"));
        }
    }

    @Test
    void localMockDoesNotBypassAdminTokenForSourcePreparation() throws Exception {
        var environment = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", "true");
        environment.setActiveProfiles("local");
        String path = "/api/test-projects/00000000-0000-0000-0000-000000000001/scenarios/"
                + "00000000-0000-0000-0000-000000000002/versions/00000000-0000-0000-0000-000000000003/robot-source";
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("configured-test-token", environment)).build();

        mvc.perform(post(path)).andExpect(status().isUnauthorized());
        mvc.perform(post(path).header(AdminMutationFilter.HEADER, "wrong-test-token"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path).header(AdminMutationFilter.HEADER, "configured-test-token"))
                .andExpect(status().isOk());
    }

    @Test
    void localBypassRequiresEnabledMockAndOnlyLocalProfile() throws Exception {
        var environment = new MockEnvironment().withProperty("edupilot.security.local-mock.enabled", "true");
        environment.setActiveProfiles("staging");
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("", environment)).build();
        mvc.perform(post("/api/test-projects/00000000-0000-0000-0000-000000000001/test-specifications/previews"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void localCatalogPreparationBypassRequiresItsOwnExplicitFlag() throws Exception {
        var environment = new MockEnvironment()
                .withProperty("edupilot.local.catalog-preparation.enabled", "true");
        environment.setActiveProfiles("local");
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("", environment)).build();
        mvc.perform(post("/api/test-projects/00000000-0000-0000-0000-000000000001/robot-catalog/prepare-local"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/test-projects/00000000-0000-0000-0000-000000000001/robot-catalog/validate"))
                .andExpect(status().isServiceUnavailable());

        var disabled = new MockEnvironment();
        disabled.setActiveProfiles("local");
        MockMvc protectedMvc = MockMvcBuilders.standaloneSetup(new StubController())
                .addFilter(new AdminMutationFilter("", disabled)).build();
        protectedMvc.perform(post("/api/test-projects/00000000-0000-0000-0000-000000000001/robot-catalog/prepare-local"))
                .andExpect(status().isServiceUnavailable());
    }

    @RestController
    @RequestMapping("/api/test-projects")
    static class StubController {
        @GetMapping String get() { return "ok"; }
        @PostMapping String post() { return "ok"; }
        @PostMapping("/{projectId}/test-specifications/previews") String preview() { return "ok"; }
        @PostMapping("/{projectId}/scenarios/from-preview") String draft() { return "ok"; }
        @PostMapping("/{projectId}/deterministic-previews") String deterministicPreview() { return "ok"; }
        @PostMapping("/{projectId}/scenarios/from-deterministic-preview") String deterministicDraft() { return "ok"; }
        @PostMapping("/{projectId}/scenarios/other") String other() { return "ok"; }
        @PostMapping("/{projectId}/scenarios/{scenarioId}/versions/{versionId}/business-validation") String businessValidation() { return "ok"; }
        @PostMapping("/{projectId}/scenarios/{scenarioId}/versions/{versionId}/robot-source") String robotSource() { return "ok"; }
        @PostMapping("/{projectId}/robot-catalog/prepare-local") String localCatalogPreparation() { return "ok"; }
        @PostMapping("/{projectId}/robot-catalog/validate") String catalogValidate() { return "ok"; }
        @PutMapping("/{projectId}/test-specifications/previews") String previewPut() { return "ok"; }
        @PutMapping("/**") String put() { return "ok"; }
        @PatchMapping("/**") String patch() { return "ok"; }
        @DeleteMapping("/**") String delete() { return "ok"; }
    }
}
