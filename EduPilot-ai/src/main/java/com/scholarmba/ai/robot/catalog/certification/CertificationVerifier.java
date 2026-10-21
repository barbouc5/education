package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.stereotype.Component;

import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.nio.file.Files;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Component
public class CertificationVerifier {
    private final CertificationProperties properties;
    private final ObjectMapper canonical;

    public CertificationVerifier(CertificationProperties properties, ObjectMapper mapper) {
        this.properties = properties;
        this.canonical = mapper.copy().findAndRegisterModules()
                .configure(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY, true)
                .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true)
                .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
    }

    public void verify(RunnerCertification attestation, UUID projectId, long version, String nonce, Object manifest) {
        try {
            if (blank(properties.getRunnerId()) || blank(properties.getImageDigest()) || blank(properties.getKeyId())
                    || !hasTrustedPublicKey() || attestation == null
                    || !Objects.equals(attestation.projectId(), projectId)
                    || attestation.configurationVersion() != version || !Objects.equals(attestation.nonce(), nonce)
                    || !Objects.equals(attestation.runnerId(), properties.getRunnerId())
                    || !Objects.equals(attestation.imageDigest(), properties.getImageDigest())
                    || !Objects.equals(attestation.keyId(), properties.getKeyId())
                    || attestation.verifiedAt() == null || attestation.expiresAt() == null
                    || attestation.verifiedAt().isAfter(Instant.now().plusSeconds(60))
                    || !attestation.expiresAt().isAfter(Instant.now()) || !hash(manifest).equals(attestation.manifestHash())) {
                throw rejected();
            }
            RunnerCertification unsigned = new RunnerCertification(attestation.projectId(), attestation.configurationVersion(),
                    attestation.manifestHash(), attestation.runnerId(), attestation.verifierVersion(),
                    attestation.imageDigest(), attestation.verifiedAt(), attestation.expiresAt(), attestation.nonce(),
                    attestation.resources(), attestation.keywords(), attestation.keyId(), null);
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(trustedPublicKey()));
            Signature signature = Signature.getInstance("Ed25519");
            signature.initVerify(key);
            signature.update(bytes(unsigned));
            if (blank(attestation.signature()) || !signature.verify(Base64.getDecoder().decode(attestation.signature()))) {
                throw rejected();
            }
            verifyReportMatchesManifest(attestation, manifest);
        } catch (CertificationRejected exception) {
            throw exception;
        } catch (Exception exception) {
            throw rejected();
        }
    }

    public String hash(Object value) {
        try { return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes(value))); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }

    byte[] canonicalBytes(Object value) { return bytes(value); }

    private void verifyReportMatchesManifest(RunnerCertification attestation, Object manifest) {
        if (!(manifest instanceof Map<?, ?> map) || !(map.get("resources") instanceof List<?> resources)
                || !(map.get("keywords") instanceof List<?> keywords) || attestation.resources() == null
                || attestation.keywords() == null || attestation.resources().size() != resources.size()
                || attestation.keywords().size() != keywords.size()) throw rejected();
        for (int index = 0; index < resources.size(); index++) {
            if (!(resources.get(index) instanceof Map<?, ?> expected) || !(expected.get("relativePath") instanceof String path)
                    || !Objects.equals(path, attestation.resources().get(index).relativePath())
                    || blank(attestation.resources().get(index).sha256())) throw rejected();
        }
        for (int index = 0; index < keywords.size(); index++) {
            if (!(keywords.get(index) instanceof Map<?, ?> expected) || !(expected.get("name") instanceof String name)
                    || !(expected.get("arguments") instanceof List<?> arguments)
                    || !Objects.equals(name, attestation.keywords().get(index).name())
                    || !attestation.keywords().get(index).found()
                    || !argumentNames(arguments).equals(attestation.keywords().get(index).arguments())) throw rejected();
        }
    }

    private List<String> argumentNames(List<?> arguments) {
        try { return arguments.stream().map(argument -> (Map<?, ?>) argument)
                .map(argument -> (String) argument.get("name")).toList(); }
        catch (RuntimeException exception) { throw rejected(); }
    }

    private boolean blank(String value) { return value == null || value.isBlank(); }
    private boolean hasTrustedPublicKey() { return properties.getPublicKeyFile() != null || !blank(properties.getPublicKey()); }
    private byte[] trustedPublicKey() throws Exception {
        if (properties.getPublicKeyFile() != null) return Files.readAllBytes(properties.getPublicKeyFile());
        return Base64.getDecoder().decode(properties.getPublicKey());
    }
    private byte[] bytes(Object value) {
        try { return canonical.writeValueAsBytes(value); }
        catch (Exception exception) { throw new IllegalStateException(exception); }
    }
    private CertificationRejected rejected() { return new CertificationRejected(); }
    public static class CertificationRejected extends RuntimeException { }
}
