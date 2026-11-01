package com.scholarmba.ai.project.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Set;
import java.util.UUID;
import static com.scholarmba.ai.project.security.ProjectAuthorizationService.Permission;

@Repository
public class ProjectActorPermissionRepository {
    private final JdbcTemplate jdbc;
    public ProjectActorPermissionRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public boolean contains(ActorIdentity actor, UUID project, Permission permission) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM edupilot_test.test_project_actor_permission
              WHERE project_id=? AND actor_id=? AND actor_origin=? AND permission=?)
            """, Boolean.class, project, actor.id(), actor.origin().name(), permission.name()));
    }
    public void grant(ActorIdentity actor, UUID project, Set<Permission> permissions,
                      String source, String operator, String justification) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Permission grants require the project transaction");
        for (var permission : permissions.stream().sorted().toList()) jdbc.update("""
            INSERT INTO edupilot_test.test_project_actor_permission
              (project_id,actor_id,actor_origin,permission,grant_source,granted_by,granted_by_origin,operator_reference,justification)
            VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT (project_id,actor_id,actor_origin,permission) DO NOTHING
            """, project, actor.id(), actor.origin().name(), permission.name(), source, actor.id(),
                actor.origin().name(), operator, justification);
    }
}
