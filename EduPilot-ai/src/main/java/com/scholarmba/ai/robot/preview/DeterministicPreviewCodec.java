package com.scholarmba.ai.robot.preview;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Canonical serialization and server-authenticated integrity for deterministic preview proofs. */
@Component
public class DeterministicPreviewCodec {
    private final ObjectMapper json;
    private final String keyId;
    private final String integrityKey;
    private final Map<String, byte[]> verificationKeys;

    @Autowired
    public DeterministicPreviewCodec(ObjectMapper mapper,
            @Value("${edupilot.robot.deterministic-preview.integrity-key-id:}") String keyId,
            @Value("${edupilot.robot.deterministic-preview.integrity-key:}") String integrityKey,
            @Value("${edupilot.robot.deterministic-preview.integrity-previous-keys:}") String previousKeys) {
        this.json = mapper.copy().findAndRegisterModules()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
        this.keyId = keyId == null ? "" : keyId.trim();
        this.integrityKey = integrityKey == null ? "" : integrityKey;
        this.verificationKeys = parseKeys(this.keyId, this.integrityKey, previousKeys);
    }

    /** Test/source compatible constructor with no previous verification keys. */
    public DeterministicPreviewCodec(ObjectMapper mapper, String keyId, String integrityKey) {
        this(mapper, keyId, integrityKey, "");
    }

    public String keyId() {
        requireKey();
        return keyId;
    }

    public String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (Exception exception) {
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_CONTENT_INVALID");
        }
    }

    public <T> T decode(String value, Class<T> type) {
        try {
            return json.readValue(value, type);
        } catch (Exception exception) {
            throw new PreviewException(409, "DETERMINISTIC_PREVIEW_CONTENT_INVALID");
        }
    }

    /** HMAC-SHA256 authenticates the proof against database-only content/hash rewriting. */
    public String authenticate(Object value) {
        requireKey();
        String proofKeyId = value instanceof DeterministicPreviewEvidence evidence
                ? evidence.integrityKeyId() : keyId;
        byte[] key = verificationKeys.get(proofKeyId);
        if (key == null) throw new PreviewException(409, "DETERMINISTIC_PREVIEW_KEY_UNKNOWN");
        return authenticate(value, key);
    }

    private String authenticate(Object value, byte[] key) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(encode(value).getBytes(StandardCharsets.UTF_8)));
        } catch (PreviewException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", exception);
        }
    }

    public boolean verify(Object value, String expectedMac) {
        if (expectedMac == null || !expectedMac.matches("[0-9a-f]{64}")) return false;
        try {
            String proofKeyId = value instanceof DeterministicPreviewEvidence evidence
                    ? evidence.integrityKeyId() : null;
            byte[] key = verificationKeys.get(proofKeyId);
            if (key == null) return false;
            return MessageDigest.isEqual(HexFormat.of().parseHex(authenticate(value, key)),
                    HexFormat.of().parseHex(expectedMac));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    public boolean knowsKey(String candidateKeyId) {
        return candidateKeyId != null && verificationKeys.containsKey(candidateKeyId);
    }

    private static Map<String, byte[]> parseKeys(String activeId, String activeKey, String previous) {
        Map<String, byte[]> keys = new LinkedHashMap<>();
        if (activeId != null && !activeId.isBlank() && activeKey != null
                && activeKey.getBytes(StandardCharsets.UTF_8).length >= 32)
            keys.put(activeId, activeKey.getBytes(StandardCharsets.UTF_8));
        if (previous == null || previous.isBlank()) return Map.copyOf(keys);
        for (String entry : previous.split(",")) {
            int separator = entry.indexOf('=');
            if (separator < 1 || separator == entry.length() - 1)
                throw new IllegalArgumentException("Invalid deterministic preview previous-key configuration");
            String previousId = entry.substring(0, separator).trim();
            if (!previousId.matches("[A-Za-z0-9._-]{1,64}") || keys.containsKey(previousId))
                throw new IllegalArgumentException("Invalid deterministic preview previous-key identifier");
            try {
                byte[] decoded = java.util.Base64.getUrlDecoder().decode(entry.substring(separator + 1).trim());
                if (decoded.length < 32) throw new IllegalArgumentException("HMAC keys must contain at least 32 bytes");
                keys.put(previousId, decoded);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("Invalid deterministic preview previous-key encoding", exception);
            }
        }
        return Map.copyOf(keys);
    }

    private void requireKey() {
        if (keyId.isBlank() || integrityKey.getBytes(StandardCharsets.UTF_8).length < 32)
            throw new PreviewException(503, "DETERMINISTIC_PREVIEW_SIGNING_UNAVAILABLE");
    }
}
