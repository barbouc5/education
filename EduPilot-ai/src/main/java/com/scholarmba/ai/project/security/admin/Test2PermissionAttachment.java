package com.scholarmba.ai.project.security.admin;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scholarmba.ai.project.security.*;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Standalone operator tool: no Spring application, HTTP server, Flyway, Runner or background tasks. */
public final class Test2PermissionAttachment {
    public static final UUID PROJECT = UUID.fromString("23d38e21-e510-4bcc-a5aa-6f17b23c12df");
    public static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000002");
    public record Report(String mode, UUID projectId, String name, String technicalKey, UUID actorId,
                         List<String> permissions, String token) {}
    private final JdbcTemplate jdbc;
    private final LocalDraftSecurity security;
    private final ProjectActorPermissionRepository grants;
    public Test2PermissionAttachment(JdbcTemplate jdbc, LocalDraftSecurity security, ProjectActorPermissionRepository grants) {
        this.jdbc = jdbc; this.security = security; this.grants = grants;
    }
    public Report run(boolean apply, String confirmation, String expectedToken, String operator, String reason) {
        if (!org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Attachment requires an operator transaction");
        if (!security.creatorGrantsEnabled() || !security.currentActor().id().equals(ACTOR)
                || security.currentActor().origin() != ActorIdentity.Origin.SIMULATED)
            throw new IllegalStateException("Explicit local Test2 identity required");
        validateText(operator, 200); validateText(reason, 1000);
        var rows = jdbc.queryForList("SELECT * FROM edupilot_test.test_project WHERE id=? FOR UPDATE", PROJECT);
        if (rows.size() != 1 || !"EduPilot Test2".equals(rows.getFirst().get("name")))
            throw new IllegalStateException("Target identity does not match Test2");
        var row = rows.getFirst();
        var permissions = security.creatorPermissions();
        var names = permissions.stream().map(Enum::name).sorted().toList();
        String token;
        try { token = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((row + "|" + ACTOR + "|" + names).getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        if (apply) {
            if (!"EduPilot Test2".equals(confirmation) || !token.equals(expectedToken))
                throw new IllegalArgumentException("Exact name and fresh dry-run token required");
            grants.grant(security.currentActor(), PROJECT, permissions, "ADMINISTRATIVE_ATTACHMENT", operator, reason);
        }
        return new Report(apply ? "APPLIED" : "DRY_RUN", PROJECT, (String)row.get("name"),
                (String)row.get("technical_key"), ACTOR, names, token);
    }
    private static void validateText(String text, int max) {
        if (text == null || text.isBlank() || text.length() > max || text.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Operator and justification must be explicit single-line values");
    }
    public static void main(String[] args) {
        try {
            var options = new HashMap<String,String>();
            for (String arg : args) {
                int at = arg.indexOf('=');
                if (!arg.startsWith("--") || at < 3 || options.put(arg.substring(2,at),arg.substring(at+1)) != null)
                    throw new IllegalArgumentException("Expected unique --name=value arguments");
            }
            if (!Set.of("apply","confirm-name","expected-token","operator","justification").containsAll(options.keySet()))
                throw new IllegalArgumentException("Unknown option");
            if (!Set.of("true","false").contains(options.getOrDefault("apply","false"))) throw new IllegalArgumentException("Invalid apply flag");
            var env = new StandardEnvironment();
            env.setActiveProfiles(env.getProperty("spring.profiles.active", "").split(","));
            if (!env.getProperty("edupilot.security.local-mock.test2-attachment.enabled",Boolean.class,false))
                throw new IllegalStateException("Explicit operator attachment activation required");
            var source = new DriverManagerDataSource(env.getRequiredProperty("spring.datasource.url"),
                    env.getRequiredProperty("spring.datasource.username"),env.getRequiredProperty("spring.datasource.password"));
            var jdbc = new JdbcTemplate(source);
            var grants = new ProjectActorPermissionRepository(jdbc);
            var security = new LocalDraftSecurity(env,grants);
            var tool = new Test2PermissionAttachment(jdbc,security,grants);
            boolean apply = Boolean.parseBoolean(options.getOrDefault("apply","false"));
            var report = new TransactionTemplate(new DataSourceTransactionManager(source)).execute(status ->
                    tool.run(apply,options.get("confirm-name"),options.get("expected-token"),options.get("operator"),options.get("justification")));
            if (apply) org.slf4j.LoggerFactory.getLogger(Test2PermissionAttachment.class).info(
                    "Administrative attachment committed: project={} actor={} operator={} justification={}",PROJECT,ACTOR,options.get("operator"),options.get("justification"));
            System.out.println(new ObjectMapper().writeValueAsString(report));
        } catch (Exception e) {
            System.err.println("Attachment refused: " + e.getClass().getSimpleName());
            System.exit(1);
        }
    }
}
