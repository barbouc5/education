package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.scholarmba.ai.robot.preview.PreviewFixtures.*;
import com.scholarmba.ai.robot.specification.BusinessCapabilityType;
import com.scholarmba.ai.robot.specification.RobotCapabilityRegistry;
import com.scholarmba.ai.robot.specification.DeterministicScenarioMappingService;
import com.scholarmba.ai.robot.specification.DeterministicRobotPlanAssembler;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import org.mockito.ArgumentCaptor;

/** Real Boot 3.3 YAML/configtree loading and real @Value injection, no DB or real secrets. */
class DeterministicPreviewConfigurationTest {
    @TempDir Path directory;
    static final String PREFIX = "edupilot.robot.deterministic-preview.";
    static final String SYNTHETIC_KEY = "test-only-" + "x".repeat(54); // 64 synthetic UTF-8 bytes.

    @Configuration(proxyBeanMethods = false)
    @Import(DeterministicPreviewCodec.class)
    static class Beans {
        @Bean ObjectMapper objectMapper() { return new ObjectMapper(); }
    }

    AnnotationConfigApplicationContext context(Map<String, Object> variables) {
        var environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables));
        ConfigDataEnvironmentPostProcessor.applyTo(environment);
        var context = new AnnotationConfigApplicationContext();
        context.setEnvironment(environment);
        context.register(Beans.class);
        context.refresh();
        return context;
    }

    @Test void diagnosticDirectEnvironmentImportWithBothFiles() throws Exception {
        Files.writeString(directory.resolve(PREFIX + "integrity-key"), SYNTHETIC_KEY);
        Files.writeString(directory.resolve(PREFIX + "integrity-key-id"), "fixture-existing-id");
        try (var context = context(Map.of("SPRING_CONFIG_IMPORT", "configtree:" + directory + "/"))) {
            var codec = context.getBean(DeterministicPreviewCodec.class);
            assertThat(codec.keyId()).isEqualTo("fixture-existing-id");
            assertThat(codec.authenticate(Map.of("probe", true))).hasSize(64);
        }
    }

    Map<String, Object> correctedConfiguration() throws Exception {
        // Use the checked-in Compose-mounted configuration, not a rewritten test policy.
        Path source = Path.of(System.getProperty("edupilot.dev.design-config", "../integration/dev-design.properties"));
        Path configuration = directory.resolve("dev-design.properties");
        Files.writeString(configuration, Files.readString(source)
                .replace("/run/secrets/it-design/", directory.toString().replace('\\', '/') + "/"));
        return new HashMap<>(Map.of("SPRING_CONFIG_ADDITIONAL_LOCATION", configuration.toUri().toString(),
                "IT_DESIGN_HMAC_KEY_ID", "it-design-hmac-v1"));
    }

    DeterministicPreviewService service(DeterministicPreviewCodec codec, DeterministicPreviewRepository repository) {
        var authorization = mock(RobotPlanPreviewService.class);
        var validation = mock(PreviewValidationService.class);
        when(authorization.authorize(PROJECT)).thenReturn(ACTOR);
        when(validation.designCatalog(PROJECT)).thenReturn(CATALOG);
        var registry = new RobotCapabilityRegistry();
        var validator = new RobotPlanValidator();
        return new DeterministicPreviewService(authorization, validation,
                new DeterministicScenarioMappingService(registry, validator),
                new DeterministicRobotPlanAssembler(registry, validator), repository,
                codec, new PreviewCodec(new ObjectMapper()), Duration.ofMinutes(10));
    }

    DeterministicPreviewRequest request() {
        return new DeterministicPreviewRequest("Vérifier élèves", "Configuration HMAC isolée", List.of(
                new DeterministicPreviewRequest.Step(BusinessCapabilityType.NAVIGATION, Map.of("route", "/eleves")),
                new DeterministicPreviewRequest.Step(BusinessCapabilityType.PAGE_TITLE_VERIFICATION, Map.of("expectedTitle", "élèves"))));
    }

    @Test void originalConfigurationWithKeyOnlyReproducesTheReportedRefusal() throws Exception {
        Files.writeString(directory.resolve(PREFIX + "integrity-key"), SYNTHETIC_KEY);
        try (var context = context(Map.of("SPRING_CONFIG_IMPORT", "configtree:" + directory + "/"))) {
            assertThatThrownBy(() -> context.getBean(DeterministicPreviewCodec.class).keyId())
                    .isInstanceOf(PreviewException.class).hasMessage("DETERMINISTIC_PREVIEW_SIGNING_UNAVAILABLE");
        }
    }

    @Test void existingKeyAloneProducesAnAuthenticatedPreviewWithStableFallbackId() throws Exception {
        Path key = directory.resolve(PREFIX + "integrity-key");
        Files.writeString(key, SYNTHETIC_KEY);
        var settings = correctedConfiguration();
        String firstMac;
        try (var context = context(settings)) {
            var codec = context.getBean(DeterministicPreviewCodec.class);
            assertThat(codec.keyId()).isEqualTo("it-design-hmac-v1");
            var repository = mock(DeterministicPreviewRepository.class);
            var receipt = service(codec, repository).create(PROJECT, request());
            var evidence = ArgumentCaptor.forClass(DeterministicPreviewEvidence.class);
            var mac = ArgumentCaptor.forClass(String.class);
            verify(repository).insert(evidence.capture(), anyString(), mac.capture());
            assertThat(receipt.generationMode()).isEqualTo("DETERMINISTIC");
            assertThat(receipt.validation().status()).isEqualTo("VALID");
            assertThat(receipt.assembly().plan().steps()).extracting(step -> step.keyword())
                    .containsExactly("Aller a la page EduPilot", "Verifier le titre de page");
            assertThat(receipt.assembly().plan().steps().get(1).arguments()).containsExactly("élèves");
            assertThat(codec.verify(evidence.getValue(), mac.getValue())).isTrue();
            firstMac = codec.authenticate(Map.of("restartProbe", true));
        }
        try (var restarted = context(settings)) {
            assertThat(restarted.getBean(DeterministicPreviewCodec.class).authenticate(Map.of("restartProbe", true)))
                    .isEqualTo(firstMac);
        }
        assertThat(Files.readString(key)).isEqualTo(SYNTHETIC_KEY);
        assertThat(Files.exists(directory.resolve(PREFIX + "integrity-key-id"))).isFalse();
    }

    @Test void existingIdentifierFileOverridesTheFallbackAndIsPreserved() throws Exception {
        Files.writeString(directory.resolve(PREFIX + "integrity-key"), SYNTHETIC_KEY);
        Files.writeString(directory.resolve(PREFIX + "integrity-key-id"), "original-it-id");
        try (var context = context(correctedConfiguration())) {
            assertThat(context.getBean(DeterministicPreviewCodec.class).keyId()).isEqualTo("original-it-id");
        }
    }

    @Test void systemEnvironmentCanonicalValuesOverrideConfigData() throws Exception {
        Files.writeString(directory.resolve(PREFIX + "integrity-key"), SYNTHETIC_KEY);
        Files.writeString(directory.resolve(PREFIX + "integrity-key-id"), "file-id");
        var settings = correctedConfiguration();
        settings.put("EDUPILOT_ROBOT_DETERMINISTIC_PREVIEW_INTEGRITY_KEY_ID", "environment-id");
        try (var context = context(settings)) {
            assertThat(context.getBean(DeterministicPreviewCodec.class).keyId()).isEqualTo("environment-id");
        }
    }

    @Test void packagedPlaceholderAliasDoesNotOverrideImportedIdentifier() throws Exception {
        Files.writeString(directory.resolve(PREFIX + "integrity-key"), SYNTHETIC_KEY);
        Files.writeString(directory.resolve(PREFIX + "integrity-key-id"), "file-id");
        var settings = correctedConfiguration();
        settings.put("DETERMINISTIC_PREVIEW_INTEGRITY_KEY_ID", "packaged-placeholder-id");
        try (var context = context(settings)) {
            assertThat(context.getBean(DeterministicPreviewCodec.class).keyId()).isEqualTo("file-id");
        }
    }

    void assertPreviewRefusedWithoutPersistence() throws Exception {
        try (var context = context(correctedConfiguration())) {
            var repository = mock(DeterministicPreviewRepository.class);
            assertThatThrownBy(() -> service(context.getBean(DeterministicPreviewCodec.class), repository).create(PROJECT, request()))
                    .isInstanceOf(PreviewException.class).hasMessage("DETERMINISTIC_PREVIEW_SIGNING_UNAVAILABLE");
            verifyNoInteractions(repository);
        }
    }

    @Test void absentKeyCannotCreateAPreview() throws Exception {
        assertPreviewRefusedWithoutPersistence();
    }

    @Test void shortKeyCannotCreateAPreview() throws Exception {
        Files.writeString(directory.resolve(PREFIX + "integrity-key"), "too-short");
        assertPreviewRefusedWithoutPersistence();
    }

    @Test void explicitlyEmptyIdentifierCannotCreateAPreview() throws Exception {
        Files.writeString(directory.resolve(PREFIX + "integrity-key"), SYNTHETIC_KEY);
        Files.writeString(directory.resolve(PREFIX + "integrity-key-id"), "");
        assertPreviewRefusedWithoutPersistence();
    }

    @Test void previousVerificationKeysRemainAvailable() throws Exception {
        Files.writeString(directory.resolve(PREFIX + "integrity-key"), SYNTHETIC_KEY);
        Files.writeString(directory.resolve(PREFIX + "integrity-previous-keys"), "old-id=" +
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("old-synthetic-material-for-tests-only".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        try (var context = context(correctedConfiguration())) {
            assertThat(context.getBean(DeterministicPreviewCodec.class).knowsKey("old-id")).isTrue();
        }
    }

    @Test void restResponseSerializesExactlyTwoOrderedStepsAndTheUtf8Title() throws Exception {
        Files.writeString(directory.resolve(PREFIX + "integrity-key"), SYNTHETIC_KEY);
        try (var context = context(correctedConfiguration())) {
            var repository = mock(DeterministicPreviewRepository.class);
            var controller = new DeterministicPreviewController(
                    service(context.getBean(DeterministicPreviewCodec.class), repository));
            var mvc = org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(controller).build();
            var mapper = new ObjectMapper().findAndRegisterModules();
            var response = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                            .post("/api/test-projects/{projectId}/deterministic-previews", PROJECT)
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsBytes(request())))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isCreated())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                            .contentTypeCompatibleWith(org.springframework.http.MediaType.APPLICATION_JSON))
                    .andReturn().getResponse();
            // Decode the actual Jackson response bytes, as the PowerShell probe must do.
            var tree = mapper.readTree(response.getContentAsByteArray());
            var steps = tree.path("assembly").path("plan").path("steps");
            assertThat(steps.isArray()).isTrue();
            assertThat(steps.size()).isEqualTo(2);
            assertThat(steps.get(0).path("keyword").asText()).isEqualTo("Aller a la page EduPilot");
            assertThat(steps.get(0).path("arguments")).isEqualTo(mapper.readTree("[\"/eleves\"]"));
            assertThat(steps.get(1).path("keyword").asText()).isEqualTo("Verifier le titre de page");
            assertThat(steps.get(1).path("arguments")).isEqualTo(mapper.readTree("[\"élèves\"]"));
            assertThat(new String(response.getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8))
                    .contains("élèves");
        }
    }
}
