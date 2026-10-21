package com.scholarmba.robotrunner.model;

/** Attestation absente lorsque le rapport physique contient au moins une erreur. */
public record ResourceCertificationResponse(ResourceVerificationReport report,
                                            ResourceCertificationAttestation attestation) { }
