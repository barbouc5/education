package com.scholarmba.ai.project.security;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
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

class AdminMutationFilterTest {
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

    @RestController
    @RequestMapping("/api/test-projects")
    static class StubController {
        @GetMapping String get() { return "ok"; }
        @PostMapping String post() { return "ok"; }
        @PutMapping("/**") String put() { return "ok"; }
        @PatchMapping("/**") String patch() { return "ok"; }
        @DeleteMapping("/**") String delete() { return "ok"; }
    }
}
