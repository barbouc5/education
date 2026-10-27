package com.scholarmba.ai.robot.execution.client;

import com.scholarmba.ai.robot.execution.dto.VerifiedRobotExecutionRequest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HexFormat;

/** Must remain byte-for-byte interoperable with the Runner's length-prefixed canonical form. */
public final class VerifiedRequestSignature {
    private VerifiedRequestSignature() { }

    public static String sign(VerifiedRobotExecutionRequest request, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(canonical(request).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", exception);
        }
    }

    static String canonical(VerifiedRobotExecutionRequest request) {
        StringBuilder value = new StringBuilder();
        field(value, Integer.toString(request.schemaVersion()));
        field(value, text(request.authorizationId()));
        field(value, text(request.issuedAt()));
        field(value, text(request.expiresAt()));
        field(value, request.suiteReference());
        field(value, request.suiteSha256());
        field(value, Long.toString(request.suiteBytes()));
        request.resources().stream().sorted(Comparator.comparing(r -> r.relativePath())).forEach(resource -> {
            field(value, resource.relativePath()); field(value, resource.sha256());
        });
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
