package com.scholarmba.ai.cleanup;

import com.scholarmba.ai.project.security.ProjectAccessGuard;
import com.scholarmba.ai.robot.preview.PreviewException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Physical deletion is deliberately narrower than existing administrative editing. */
@Service
public class DeletionService {
    public enum Target { PROJECT, SCENARIO, VERSION, KEYWORD, ARGUMENT, CATALOG }
    public record Key(UUID project, Target type, UUID parent, UUID item) {}
    public record Options(String name, String token, boolean allowed, List<String> blockers, boolean archivable) {
        public Options(String name, String token, boolean allowed, List<String> blockers) {
            this(name, token, allowed, blockers, false);
        }
    }
    public record Confirmation(String confirmationName, String expectedToken) {}
    private final JdbcTemplate jdbc;
    private final ProjectAccessGuard access;

    public DeletionService(JdbcTemplate jdbc, ProjectAccessGuard access) { this.jdbc = jdbc; this.access = access; }

    @Transactional
    public Options options(Key key) { return inspect(key); }

    @Transactional
    public void delete(Key key, Confirmation confirmation) {
        Options options = inspect(key); // same transaction, locks held until commit
        if (confirmation == null || confirmation.confirmationName() == null || confirmation.expectedToken() == null)
            throw new PreviewException(400, "DELETION_CONFIRMATION_REQUIRED");
        if (!options.token().equals(confirmation.expectedToken()))
            throw new PreviewException(409, "DELETION_CONFLICT");
        if (!options.name().equals(confirmation.confirmationName()))
            throw new PreviewException(400, "DELETION_NAME_MISMATCH");
        if (!options.allowed()) throw new DeletionBlockedException(options.blockers());
        UUID p = key.project(), id = key.item();
        switch (key.type()) {
            case PROJECT -> {
                clearCatalog(p);
                jdbc.update("DELETE FROM edupilot_test.test_environment WHERE project_id=?", p);
                jdbc.update("DELETE FROM edupilot_test.test_project_actor_permission WHERE project_id=?", p);
                jdbc.update("DELETE FROM edupilot_test.test_project WHERE id=?", p);
            }
            case SCENARIO -> {
                cleanDraftEvidence(p, id, null);
                jdbc.update("DELETE FROM edupilot_test.test_robot_scenario_version WHERE project_id=? AND scenario_id=?", p, id);
                jdbc.update("DELETE FROM edupilot_test.test_robot_scenario WHERE project_id=? AND id=?", p, id);
            }
            case VERSION -> {
                cleanDraftEvidence(p, key.parent(), id);
                jdbc.update("DELETE FROM edupilot_test.test_robot_scenario_version WHERE project_id=? AND scenario_id=? AND id=?", p, key.parent(), id);
            }
            case KEYWORD -> {
                jdbc.update("DELETE FROM edupilot_test.test_robot_keyword WHERE project_id=? AND id=?", p, id);
                invalidate(p);
            }
            case ARGUMENT -> {
                jdbc.update("DELETE FROM edupilot_test.test_robot_keyword_argument WHERE id=? AND keyword_id=?", id, key.parent());
                invalidate(p);
            }
            case CATALOG -> { clearCatalog(p); invalidate(p); }
        }
    }

    private Options inspect(Key key) {
        access.requireAccess(key.project());
        var project = row("SELECT * FROM edupilot_test.test_project WHERE id=? FOR UPDATE", key.project());
        var blockers = new ArrayList<String>();
        var stamp = new ArrayList<Object>(); stamp.add(project);
        String name;
        boolean archivable = false;
        switch (key.type()) {
            case PROJECT -> {
                name = (String) project.get("name");
                projectBlockers(key.project(), blockers);
                stamp.add(jdbc.queryForList("SELECT * FROM edupilot_test.test_environment WHERE project_id=? ORDER BY id", key.project()));
                stamp.add(jdbc.queryForList("SELECT * FROM edupilot_test.test_robot_keyword WHERE project_id=? ORDER BY id", key.project()));
            }
            case SCENARIO, VERSION -> {
                UUID scenario = key.type() == Target.SCENARIO ? key.item() : key.parent();
                var identity = row("SELECT * FROM edupilot_test.test_robot_scenario WHERE project_id=? AND id=? FOR UPDATE", key.project(), scenario);
                stamp.add(identity);
                var versions = jdbc.queryForList("SELECT * FROM edupilot_test.test_robot_scenario_version WHERE project_id=? AND scenario_id=? ORDER BY id FOR UPDATE", key.project(), scenario);
                stamp.add(versions);
                if (count("test_robot_business_validation", "project_id=? AND scenario_id=?", key.project(), scenario) > 0)
                    blockers.add("Ce scénario possède une validation métier historique : toutes ses versions doivent être conservées.");
                // Scope the confirmation to technical evidence too, never just to the current status.
                for (var v : versions) {
                    stamp.add(jdbc.queryForList("SELECT * FROM edupilot_test.test_robot_scenario_provenance WHERE project_id=? AND version_id=? ORDER BY version_id FOR UPDATE", key.project(), v.get("id")));
                    stamp.add(jdbc.queryForList("SELECT * FROM edupilot_test.test_robot_plan_preview WHERE project_id=? AND version_id=? ORDER BY id FOR UPDATE", key.project(), v.get("id")));
                }
                archivable = key.type() == Target.SCENARIO && "ACTIVE".equals(identity.get("status"));
                if (key.type() == Target.SCENARIO) {
                    name = (String) identity.get("business_name");
                    for (var version : versions) versionBlockers(key.project(), version, blockers);
                } else {
                    var version = versions.stream().filter(v -> key.item().equals(v.get("id"))).findFirst()
                            .orElseThrow(() -> new PreviewException(404, "DELETION_TARGET_NOT_FOUND"));
                    name = "V" + version.get("version_number");
                    versionBlockers(key.project(), version, blockers);
                }
            }
            case KEYWORD, ARGUMENT -> {
                catalogBlockers(key.project(), blockers);
                UUID keywordId = key.type() == Target.KEYWORD ? key.item() : key.parent();
                var keyword = row("SELECT * FROM edupilot_test.test_robot_keyword WHERE project_id=? AND id=? FOR UPDATE", key.project(), keywordId);
                stamp.add(keyword);
                if (key.type() == Target.KEYWORD) {
                    name = (String) keyword.get("name");
                    if (count("test_project_robot_profile", "project_id=? AND (test_setup_keyword=? OR test_teardown_keyword=?)",
                            key.project(), name, name) > 0) blockers.add("Mot-clé utilisé par le profil Robot.");
                } else {
                    var argument = row("SELECT * FROM edupilot_test.test_robot_keyword_argument WHERE keyword_id=? AND id=? FOR UPDATE", keywordId, key.item());
                    name = (String) argument.get("name"); stamp.add(argument);
                    if (count("test_robot_keyword_argument", "keyword_id=? AND position>?", keywordId, argument.get("position")) > 0)
                        blockers.add("Seul le dernier argument peut être retiré sans déplacer les autres positions.");
                }
                stamp.add(jdbc.queryForList("SELECT * FROM edupilot_test.test_robot_keyword_argument WHERE keyword_id=? ORDER BY position", keywordId));
            }
            case CATALOG -> {
                name = "Configuration Robot";
                stamp.add(row("SELECT * FROM edupilot_test.test_project_robot_profile WHERE project_id=? FOR UPDATE", key.project()));
                catalogBlockers(key.project(), blockers);
            }
            default -> throw new PreviewException(400, "DELETION_TARGET_INVALID");
        }
        // Every dependency is checked again under the same locks at deletion time.
        return new Options(name, hash(key + "|" + stamp), blockers.isEmpty(), blockers.stream().distinct().toList(), archivable && !blockers.isEmpty());
    }

    private void projectBlockers(UUID project, List<String> blockers) {
        catalogBlockers(project, blockers);
        // Counts are scoped in SQL. Existing blockers remain conservative for JSON references.
        blockers.remove("Le projet contient des scénarios et leurs références de catalogue.");
        blockers.remove("Des attestations physiques doivent être conservées, même expirées.");
        addCount(blockers, count("test_robot_scenario", "project_id=?", project), "scénario associé", "scénarios associés");
        addCount(blockers, count("test_robot_scenario_version", "project_id=? AND publication_status='PUBLISHED'", project), "version publiée à conserver", "versions publiées à conserver");
        addCount(blockers, count("test_robot_execution", "project_id=?", project), "exécution à conserver", "exécutions à conserver");
        long reports = jdbc.queryForObject("SELECT COUNT(*) FROM edupilot_test.test_robot_execution_report r JOIN edupilot_test.test_robot_execution e ON e.id=r.execution_id WHERE e.project_id=?", Long.class, project);
        addCount(blockers, reports, "rapport Robot à conserver", "rapports Robot à conserver");
        addCount(blockers, count("test_project_robot_resource_certification", "project_id=?", project), "certification à conserver, même expirée", "certifications à conserver, même expirées");
    }
    private void addCount(List<String> blockers, long count, String singular, String plural) {
        if (count > 0) blockers.add(count + " " + (count == 1 ? singular : plural) + ".");
    }

    private void catalogBlockers(UUID project, List<String> blockers) {
        if (count("test_robot_scenario", "project_id=?", project) > 0) blockers.add("Le projet contient des scénarios et leurs références de catalogue.");
        if (count("test_robot_plan_preview", "project_id=?", project) > 0) blockers.add("Des prévisualisations D6 doivent être conservées.");
        if (count("test_project_robot_resource_certification", "project_id=?", project) > 0) blockers.add("Des attestations physiques doivent être conservées, même expirées.");
        if (count("test_project_robot_profile", "project_id=? AND (validated_at IS NOT NULL OR activated_at IS NOT NULL OR catalog_configured=TRUE OR design_enabled=TRUE)", project) > 0)
            blockers.add("La configuration Robot est validée ou active. Utilisez les opérations de désactivation existantes.");
    }

    private void versionBlockers(UUID project, Map<String, Object> version, List<String> blockers) {
        Object id = version.get("id");
        if (count("test_robot_business_validation", "project_id=? AND version_id=?", project, id) > 0)
            blockers.add("La validation métier est immuable.");
        if (count("test_robot_source_preparation", "project_id=? AND version_id=?", project, id) > 0)
            blockers.add("La préparation de source doit être conservée.");
        if (count("test_robot_publication_operation", "project_id=? AND version_id=?", project, id) > 0)
            blockers.add("Une opération de publication durable doit être conservée.");
        if (!"DRAFT".equals(version.get("publication_status"))) blockers.add("Une version publiée doit être conservée.");
        if (count("test_robot_execution", "project_id=? AND scenario_version_id=?", project, id) > 0) blockers.add("Des exécutions et rapports doivent être conservés.");
        if (count("test_robot_structured_edit", "project_id=? AND (version_id=? OR source_version_id=?)", project, id, id) > 0)
            blockers.add("Les révisions structurées et leur provenance doivent être conservées.");
        // A preview/provenance pair is disposable only when it belongs exclusively to this version.
        long inconsistent = jdbc.queryForObject("""
                SELECT COUNT(*) FROM edupilot_test.test_robot_scenario_provenance r
                  JOIN edupilot_test.test_robot_plan_preview p ON p.id=r.preview_id
                 WHERE r.project_id=? AND r.version_id=?
                   AND (p.project_id<>r.project_id OR p.version_id IS DISTINCT FROM r.version_id
                        OR p.scenario_id IS DISTINCT FROM ? OR p.consumed_at IS NULL)
                """, Long.class, project, id, version.get("scenario_id"));
        inconsistent += jdbc.queryForObject("""
                SELECT COUNT(*) FROM edupilot_test.test_robot_plan_preview p
                 WHERE p.project_id=? AND p.version_id=? AND
                   (p.scenario_id IS DISTINCT FROM ? OR EXISTS (
                    SELECT 1 FROM edupilot_test.test_robot_scenario_provenance r
                     WHERE r.preview_id=p.id AND (r.project_id<>p.project_id OR r.version_id<>p.version_id)))
                """, Long.class, project, id, version.get("scenario_id"));
        if (inconsistent > 0) blockers.add("Les preuves D6 ne sont pas exclusivement rattachées à ce brouillon.");
        if (count("test_robot_scenario_version_lineage", "project_id=? AND (version_id=? OR base_version_id=?)", project, id, id) > 0)
            blockers.add("Cette version participe à une filiation immuable V15 (version source ou dérivée).");

    }

    /** Parent/version locks and eligibility have already been acquired by inspect(). */
    private void cleanDraftEvidence(UUID project, UUID scenario, UUID version) {
        var ids = jdbc.queryForList("SELECT id FROM edupilot_test.test_robot_scenario_version WHERE project_id=? AND scenario_id=?"
                + (version == null ? "" : " AND id=?"), version == null ? new Object[]{project, scenario} : new Object[]{project, scenario, version});
        for (var row : ids) {
            Object id = row.get("id");
            jdbc.update("DELETE FROM edupilot_test.test_robot_scenario_provenance WHERE project_id=? AND version_id=?", project, id);
            jdbc.update("DELETE FROM edupilot_test.test_robot_plan_preview WHERE project_id=? AND scenario_id=? AND version_id=?", project, scenario, id);
        }
    }

    private Map<String, Object> row(String sql, Object... arguments) {
        return jdbc.queryForList(sql, arguments).stream().findFirst()
                .orElseThrow(() -> new PreviewException(404, "DELETION_TARGET_NOT_FOUND"));
    }
    private long count(String table, String predicate, Object... values) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM edupilot_test." + table + " WHERE " + predicate, Long.class, values);
    }
    private void clearCatalog(UUID project) {
        // Only existing argument/value cascades are used. Global resources and filesystem artifacts are untouched.
        jdbc.update("DELETE FROM edupilot_test.test_robot_keyword WHERE project_id=?", project);
        jdbc.update("DELETE FROM edupilot_test.test_project_robot_profile WHERE project_id=?", project);
        jdbc.update("DELETE FROM edupilot_test.test_project_robot_resource WHERE project_id=?", project);
    }
    private void invalidate(UUID project) {
        jdbc.update("UPDATE edupilot_test.test_project SET configuration_version=configuration_version+1 WHERE id=?", project);
        jdbc.update("UPDATE edupilot_test.test_project_robot_profile SET design_enabled=FALSE, catalog_configured=FALSE, resources_configured=FALSE, validated_at=NULL, validated_configuration_version=NULL, activated_at=NULL WHERE project_id=?", project);
    }
    private String hash(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
