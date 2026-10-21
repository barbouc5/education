package com.scholarmba.ai.robot.specification;

/** Safe, attributable context returned by the local retrieval boundary. */
public record BusinessKnowledge(String id, String type, String projectId, long catalogConfigurationVersion,
                                String content, String provenance, int relevanceScore, String confidence) { }
