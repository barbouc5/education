package com.scholarmba.ai.robot.catalog.admin.service;

import com.scholarmba.ai.project.model.ProjectNotFoundException;
import com.scholarmba.ai.robot.catalog.RobotKeywordCatalogService;
import com.scholarmba.ai.robot.catalog.admin.dto.*;
import com.scholarmba.ai.robot.catalog.admin.repository.RobotCatalogAdminWriteRepository;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Seeds only an entirely absent catalogue. Never copies a project's configuration or V4 proofs. */
@Service
public class StandardRobotCatalogProvisioning {
    private final JdbcTemplate jdbc;
    private final RobotCatalogAdminWriteRepository writes;
    private final RobotKeywordCatalogService definitions;
    private final ApplicationEventPublisher events;

    public StandardRobotCatalogProvisioning(JdbcTemplate jdbc, RobotCatalogAdminWriteRepository writes,
                                            RobotKeywordCatalogService definitions, ApplicationEventPublisher events) {
        this.jdbc = jdbc; this.writes = writes; this.definitions = definitions; this.events = events;
    }

    @Transactional
    public boolean initializeIfAbsent(UUID project) { return initialize(project, true); }

    /** Explicit repair orchestrates certification itself, avoiding a second after-commit attempt. */
    @Transactional
    public boolean initializeForRepair(UUID project) { return initialize(project, false); }

    private boolean initialize(UUID project, boolean requestCertification) {
        long version = writes.lockProjectVersion(project).orElseThrow(ProjectNotFoundException::new);
        // Never complete a partial/custom catalogue by guessing what its author intended.
        Integer existing = jdbc.queryForObject("""
                SELECT (SELECT count(*) FROM edupilot_test.test_project_robot_profile WHERE project_id=?)
                     + (SELECT count(*) FROM edupilot_test.test_project_robot_resource WHERE project_id=?)
                     + (SELECT count(*) FROM edupilot_test.test_robot_keyword WHERE project_id=?)
                """, Integer.class, project, project, project);
        if (existing != null && existing > 0) return false;
        UUID resource = jdbc.query("""
                SELECT id FROM edupilot_test.robot_resource
                WHERE technical_key='common' AND relative_path='common.robot' AND active FOR SHARE
                """, (rs, row) -> rs.getObject(1, UUID.class)).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("STANDARD_ROBOT_RESOURCE_UNAVAILABLE"));
        var catalog = definitions.getCatalog();
        writes.associateResource(project, resource, 0);
        writes.upsertProfile(project, new RobotProfileRequest(catalog.version(), "Ouvrir le navigateur",
                "Fermer le navigateur avec diagnostic", version));
        for (int order = 0; order < catalog.keywords().size(); order++) {
            var keyword = catalog.keywords().get(order);
            var args = new java.util.ArrayList<RobotKeywordArgumentRequest>();
            for (int position = 0; position < keyword.arguments().size(); position++) {
                var argument = keyword.arguments().get(position);
                args.add(new RobotKeywordArgumentRequest(position, argument.name(), argument.type(),
                        argument.maxLength(), true, argument.allowedValues()));
            }
            String normalized = Normalizer.normalize(keyword.name(), Normalizer.Form.NFD)
                    .replaceAll("\\p{M}+", "").replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
            writes.insertKeyword(project, new RobotKeywordRequest(resource, keyword.name(), null,
                    order, true, List.copyOf(args), version), normalized);
        }
        // This flag enables the engine, never V4 admission. Profile remains inactive until real proof/activation.
        jdbc.update("UPDATE edupilot_test.test_project SET robot_configured=TRUE WHERE id=?", project);
        jdbc.update("""
                INSERT INTO edupilot_test.test_project_robot_provisioning(project_id, configuration_version)
                VALUES (?, ?)
                """, project, version);
        if (requestCertification) events.publishEvent(new Requested(project)); // only after commit
        return true;
    }

    @Transactional
    public void recordResult(LocalCatalogPreparationResponse result) {
        jdbc.update("""
                UPDATE edupilot_test.test_project_robot_provisioning
                SET state=?, diagnostic=?, updated_at=CURRENT_TIMESTAMP
                WHERE project_id=? AND configuration_version=?
                """, resultState(result), result.blockedCode(),
                result.projectId(), result.configurationVersion());
    }

    static String resultState(LocalCatalogPreparationResponse result) {
        if ("READY".equals(result.status())) return "READY";
        return "RESOURCE_SHARED_BY_ACTIVE_CATALOG".equals(result.blockedCode()) ? "REVIEW_REQUIRED" : "BLOCKED";
    }

    @Transactional(readOnly = true)
    public java.util.Optional<String> diagnostic(UUID project) {
        return jdbc.query("""
                SELECT state, diagnostic FROM edupilot_test.test_project_robot_provisioning WHERE project_id=?
                """, (rs, row) -> rs.getString("state")
                + (rs.getString("diagnostic") == null ? "" : ": " + rs.getString("diagnostic")), project)
                .stream().findFirst();
    }

    public record Requested(UUID projectId) { }
}
