package com.scholarmba.robotrunner.service;

import com.scholarmba.robotrunner.model.VerifiedExecutionRequest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;

/** Length-prefixed canonical form: no JSON ordering or escaping ambiguity is security-sensitive. */
public final class VerifiedRequestSignature {
    private VerifiedRequestSignature() { }

    public static String sign(VerifiedExecutionRequest request, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonical(request).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", exception);
        }
    }

    public static boolean valid(VerifiedExecutionRequest request, String secret) {
        if (request.signature() == null || !request.signature().matches("[0-9a-f]{64}")) return false;
        return MessageDigest.isEqual(sign(request, secret).getBytes(StandardCharsets.US_ASCII),
                request.signature().getBytes(StandardCharsets.US_ASCII));
    }

    static String canonical(VerifiedExecutionRequest request) {
        StringBuilder value = new StringBuilder();
        field(value, Integer.toString(request.schemaVersion()));
        field(value, text(request.authorizationId()));
        field(value, text(request.issuedAt()));
        field(value, text(request.expiresAt()));
        field(value, request.suiteReference());
        field(value, request.suiteSha256());
        field(value, Long.toString(request.suiteBytes()));
        request.resources().stream()
                .sorted(Comparator.comparing(VerifiedExecutionRequest.ResourceExpectation::relativePath))
                .forEach(resource -> { field(value, resource.relativePath()); field(value, resource.sha256()); });
        field(value, request.imageDigest());
        field(value, request.baseUrl());
        return value.toString();
    }

    private static void field(StringBuilder target, String value) {
        String safe = value == null ? "" : value;
        target.append(safe.getBytes(StandardCharsets.UTF_8).length).append(':').append(safe);
    }

    private static String text(Object value) { return value == null ? null : value.toString(); }
}
