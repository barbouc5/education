package com.scholarmba.robotrunner.model;

import java.util.List;

/** Rapport deterministe produit par le verificateur statique dans l'image Robot. */
public record ResourceVerificationReport(boolean valid, List<VerifiedResource> resources,
                                         List<VerifiedKeyword> keywords, List<VerificationIssue> errors) {
    public record VerifiedResource(String relativePath, String sha256) { }
    public record VerifiedKeyword(String name, boolean found, List<String> arguments) { }
    public record VerificationIssue(String code, String path, String message) { }
}
