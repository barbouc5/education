package com.scholarmba.ai.robot.catalog.certification;

/** Safe eligibility result: it contains no attestation, manifest, path, hash or secret. */
public record CatalogEligibilityResult(CatalogEligibilityStatus status, String message) {
    public boolean eligible() { return status == CatalogEligibilityStatus.ELIGIBLE; }

    public static CatalogEligibilityResult eligibleResult() {
        return new CatalogEligibilityResult(CatalogEligibilityStatus.ELIGIBLE, "Catalogue certifié éligible");
    }

    public static CatalogEligibilityResult rejected(CatalogEligibilityStatus status, String message) {
        return new CatalogEligibilityResult(status, message);
    }
}
