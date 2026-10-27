package com.scholarmba.ai.robot.specification;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeterministicCapabilityControllerTest {
    @Test void exposesOnlyTheProjectScopedCapabilityDiscoveryRoute() throws Exception {
        UUID projectId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        DeterministicCapabilityDiscoveryService discovery = mock(DeterministicCapabilityDiscoveryService.class);
        when(discovery.available(projectId)).thenReturn(new DeterministicCapabilityDiscoveryService.CapabilitiesResponse(
                projectId, 16, "6.3.3", List.of(new DeterministicCapabilityDiscoveryService.CapabilityOption(
                BusinessCapabilityType.SHELL_VERIFICATION, "Vérifier le shell EduPilot", "Description", List.of()))));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new DeterministicCapabilityController(discovery))
                .setControllerAdvice(new DeterministicCapabilityExceptionHandler()).build();

        mvc.perform(get("/api/test-projects/{projectId}/deterministic-capabilities", projectId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.projectId").value(projectId.toString()))
                .andExpect(jsonPath("$.catalogConfigurationVersion").value(16))
                .andExpect(jsonPath("$.capabilities[0].id").value("SHELL_VERIFICATION"));
    }
}
