package com.scholarmba.ai.robot.specification;

import com.scholarmba.ai.project.security.ActorIdentity;
import com.scholarmba.ai.project.security.CurrentActorProvider;
import com.scholarmba.ai.project.security.ProjectAuthorizationService;
import com.scholarmba.ai.robot.RobotTestFixtures;
import com.scholarmba.ai.robot.catalog.project.DesignCatalogService;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotCatalogSnapshot;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeyword;
import com.scholarmba.ai.robot.catalog.project.ProjectRobotKeywordArgument;
import com.scholarmba.ai.robot.preview.PreviewException;
import com.scholarmba.ai.robot.service.RobotPlanValidator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeterministicCapabilityDiscoveryServiceTest {
    private static final UUID PROJECT_A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID PROJECT_B = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final ActorIdentity ACTOR = new ActorIdentity(UUID.randomUUID(), ActorIdentity.Origin.AUTHENTICATED);
    private final DesignCatalogService catalogs = mock(DesignCatalogService.class);
    private final ProjectAuthorizationService permissions = mock(ProjectAuthorizationService.class);
    private final CurrentActorProvider actors = () -> ACTOR;
    private final DeterministicCapabilityDiscoveryService discovery = new DeterministicCapabilityDiscoveryService(
            actors, permissions, catalogs, new RobotCapabilityRegistry(), new RobotPlanValidator());

    @Test void discoversThreeCompatibleBindingsAndCatalogRoutes() {
        ProjectRobotCatalogSnapshot snapshot = RobotTestFixtures.catalogSnapshot();
        when(catalogs.loadRequiredForDesign(PROJECT_A)).thenReturn(snapshot);

        var response = discovery.available(PROJECT_A);

        assertThat(response.capabilities()).extracting(DeterministicCapabilityDiscoveryService.CapabilityOption::id)
                .containsExactly(BusinessCapabilityType.NAVIGATION, BusinessCapabilityType.PAGE_TITLE_VERIFICATION,
                        BusinessCapabilityType.SHELL_VERIFICATION);
        assertThat(response.capabilities().getFirst().parameters().getFirst().allowedValues())
                .contains("/eleves").doesNotContain("UNSUPPORTED");
        assertThat(response.capabilities().get(1).parameters().getFirst())
                .extracting(DeterministicCapabilityDiscoveryService.ParameterOption::id,
                        DeterministicCapabilityDiscoveryService.ParameterOption::maxLength)
                .containsExactly("expectedTitle", 120);
        assertThat(response.capabilities().get(2).parameters()).isEmpty();
        verify(permissions).require(ACTOR, PROJECT_A, ProjectAuthorizationService.Permission.PROJECT_ACCESS);
        verify(permissions).require(ACTOR, PROJECT_A, ProjectAuthorizationService.Permission.CREATE_DRAFT);
    }

    @Test void returnsOnlyCapabilitiesFromTheSelectedProjectSnapshot() {
        ProjectRobotCatalogSnapshot source = RobotTestFixtures.catalogSnapshot();
        UUID resource = source.resources().getFirst().id();
        UUID keywordId = UUID.randomUUID();
        var shell = source.keywords().stream().filter(value -> value.name().equals("Verifier le shell EduPilot"))
                .findFirst().orElseThrow();
        ProjectRobotCatalogSnapshot projectB = new ProjectRobotCatalogSnapshot(PROJECT_B, 9, source.profile(),
                source.resources(), List.of(new ProjectRobotKeyword(keywordId, resource, shell.name(), shell.normalizedName(),
                shell.businessDescription(), 0, List.of())));
        when(catalogs.loadRequiredForDesign(PROJECT_A)).thenReturn(source);
        when(catalogs.loadRequiredForDesign(PROJECT_B)).thenReturn(projectB);

        var response = discovery.available(PROJECT_B);

        assertThat(response.projectId()).isEqualTo(PROJECT_B);
        assertThat(response.catalogConfigurationVersion()).isEqualTo(9);
        assertThat(response.capabilities()).extracting(DeterministicCapabilityDiscoveryService.CapabilityOption::id)
                .containsExactly(BusinessCapabilityType.SHELL_VERIFICATION)
                .doesNotContain(BusinessCapabilityType.NAVIGATION, BusinessCapabilityType.PAGE_TITLE_VERIFICATION);
    }

    @Test void exposesProjectSpecificCustomRoutesWithoutAStaticRouteList() {
        ProjectRobotCatalogSnapshot custom = withRoute(RobotTestFixtures.catalogSnapshot(), "/commandes");
        when(catalogs.loadRequiredForDesign(PROJECT_A)).thenReturn(custom);

        var navigation = discovery.available(PROJECT_A).capabilities().stream()
                .filter(value -> value.id() == BusinessCapabilityType.NAVIGATION).findFirst().orElseThrow();

        assertThat(navigation.parameters().getFirst().allowedValues()).containsExactly("/commandes");
    }

    @Test void hidesCapabilitiesWithMissingDuplicateOrIncompatibleKeywords() {
        ProjectRobotCatalogSnapshot source = RobotTestFixtures.catalogSnapshot();
        ProjectRobotCatalogSnapshot partial = withKeywords(source, source.keywords().stream()
                .filter(value -> value.name().equals("Verifier le shell EduPilot")).toList());
        when(catalogs.loadRequiredForDesign(PROJECT_A)).thenReturn(partial);
        assertThat(discovery.available(PROJECT_A).capabilities())
                .extracting(DeterministicCapabilityDiscoveryService.CapabilityOption::id)
                .containsExactly(BusinessCapabilityType.SHELL_VERIFICATION);

        ProjectRobotKeyword route = source.keywords().stream()
                .filter(value -> value.name().equals("Aller a la page EduPilot")).findFirst().orElseThrow();
        ProjectRobotKeyword invalid = new ProjectRobotKeyword(UUID.randomUUID(), route.resourceId(), route.name(),
                route.normalizedName(), route.businessDescription(), route.displayOrder(), List.of(
                new ProjectRobotKeywordArgument(UUID.randomUUID(), 0, "route", "TEXT", 32, true, List.of("/eleves"))));
        ProjectRobotCatalogSnapshot bad = withKeywords(source, List.of(invalid,
                source.keywords().stream().filter(value -> value.name().equals("Verifier le shell EduPilot")).findFirst().orElseThrow()));
        when(catalogs.loadRequiredForDesign(PROJECT_A)).thenReturn(bad);
        assertThat(discovery.available(PROJECT_A).capabilities())
                .extracting(DeterministicCapabilityDiscoveryService.CapabilityOption::id)
                .containsExactly(BusinessCapabilityType.SHELL_VERIFICATION);

        ProjectRobotCatalogSnapshot duplicate = withKeywords(source, List.of(route, route,
                source.keywords().stream().filter(value -> value.name().equals("Verifier le shell EduPilot")).findFirst().orElseThrow()));
        when(catalogs.loadRequiredForDesign(PROJECT_A)).thenReturn(duplicate);
        assertThat(discovery.available(PROJECT_A).capabilities())
                .extracting(DeterministicCapabilityDiscoveryService.CapabilityOption::id)
                .containsExactly(BusinessCapabilityType.SHELL_VERIFICATION);
    }

    @Test void propagatesCatalogIneligibilityInsteadOfReturningAnEmptyList() {
        when(catalogs.loadRequiredForDesign(PROJECT_A))
                .thenThrow(new com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException("blocked"));
        assertThatThrownBy(() -> discovery.available(PROJECT_A))
                .isInstanceOf(com.scholarmba.ai.robot.exception.ProjectRobotCatalogUnavailableException.class);
    }

    @Test void refusesDiscoveryWhenActorHasNoProjectPermission() {
        org.mockito.Mockito.doThrow(new PreviewException(403, "PROJECT_PERMISSION_DENIED"))
                .when(permissions).require(ACTOR, PROJECT_A, ProjectAuthorizationService.Permission.CREATE_DRAFT);
        assertThatThrownBy(() -> discovery.available(PROJECT_A))
                .isInstanceOf(PreviewException.class)
                .extracting(error -> ((PreviewException) error).status()).isEqualTo(403);
        org.mockito.Mockito.verifyNoInteractions(catalogs);
    }

    private static ProjectRobotCatalogSnapshot withKeywords(ProjectRobotCatalogSnapshot source,
                                                               List<ProjectRobotKeyword> keywords) {
        return new ProjectRobotCatalogSnapshot(source.projectId(), source.configurationVersion(), source.profile(),
                source.resources(), keywords);
    }

    private static ProjectRobotCatalogSnapshot withRoute(ProjectRobotCatalogSnapshot source, String route) {
        List<ProjectRobotKeyword> keywords = source.keywords().stream().map(keyword -> {
            if (!keyword.name().equals("Aller a la page EduPilot")) return keyword;
            var old = keyword.arguments().getFirst();
            var argument = new ProjectRobotKeywordArgument(old.id(), old.position(), old.name(), old.type(),
                    old.maxLength(), old.required(), List.of(route));
            return new ProjectRobotKeyword(keyword.id(), keyword.resourceId(), keyword.name(), keyword.normalizedName(),
                    keyword.businessDescription(), keyword.displayOrder(), List.of(argument));
        }).toList();
        return withKeywords(source, keywords);
    }
}
