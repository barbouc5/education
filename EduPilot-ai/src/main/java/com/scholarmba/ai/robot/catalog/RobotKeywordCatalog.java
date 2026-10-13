package com.scholarmba.ai.robot.catalog;

import java.util.List;

public record RobotKeywordCatalog(String version, List<RobotKeywordDefinition> keywords) {

    public RobotKeywordCatalog {
        keywords = keywords == null ? List.of() : List.copyOf(keywords);
    }
}
