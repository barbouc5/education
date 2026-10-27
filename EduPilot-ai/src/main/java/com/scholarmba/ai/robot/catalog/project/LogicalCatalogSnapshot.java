package com.scholarmba.ai.robot.catalog.project;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Logical design contract. Contains no physical hashes, certification dates or activation flags. */
public record LogicalCatalogSnapshot(UUID projectId, long configurationVersion, Profile profile,
                                     List<Resource> resources, List<ProjectRobotKeyword> keywords) {
    public LogicalCatalogSnapshot {
        resources = resources.stream().sorted(Comparator.comparingInt(Resource::importOrder).thenComparing(Resource::id)).toList();
        keywords = keywords.stream().sorted(Comparator.comparingInt(ProjectRobotKeyword::displayOrder).thenComparing(ProjectRobotKeyword::id)).toList();
    }
    public record Profile(String catalogVersion, String testSetupKeyword, String testTeardownKeyword) { }
    public record Resource(UUID id, String technicalKey, String displayName, String relativePath, int importOrder) { }

    public static LogicalCatalogSnapshot from(ProjectRobotCatalogSnapshot catalog) {
        var p = catalog.profile();
        return new LogicalCatalogSnapshot(catalog.projectId(), catalog.configurationVersion(),
                new Profile(p.catalogVersion(), p.testSetupKeyword(), p.testTeardownKeyword()),
                catalog.resources().stream().map(r -> new Resource(r.id(), r.technicalKey(), r.displayName(), r.relativePath(), r.importOrder())).toList(),
                catalog.keywords());
    }

    /** Adapter for pure mapping/plan validation only. These flags never assert physical certification. */
    public ProjectRobotCatalogSnapshot forMapping() {
        return new ProjectRobotCatalogSnapshot(projectId, configurationVersion,
                new ProjectRobotProfile(projectId, profile.catalogVersion(), profile.testSetupKeyword(), profile.testTeardownKeyword(), false, false),
                resources.stream().map(r -> new ProjectRobotResource(r.id(), r.technicalKey(), r.displayName(), r.relativePath(), null, r.importOrder())).toList(), keywords);
    }
}
