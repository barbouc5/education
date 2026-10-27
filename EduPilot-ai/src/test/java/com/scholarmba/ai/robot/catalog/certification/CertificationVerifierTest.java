package com.scholarmba.ai.robot.catalog.certification;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.security.*; import java.time.*; import java.util.*;
import static org.assertj.core.api.Assertions.*;

class CertificationVerifierTest {
 @Test void canonicalizesTemporalFieldsAsIso8601LikeRunner() {
  CertificationProperties p=new CertificationProperties();p.setRunnerId("runner");p.setImageDigest("digest");p.setKeyId("key");p.setPublicKey("unused");
  CertificationVerifier verifier=new CertificationVerifier(p,new ObjectMapper());
  RunnerCertification value=new RunnerCertification(UUID.fromString("00000000-0000-0000-0000-000000000001"),7,"a".repeat(64),"runner","1","digest",Instant.parse("2026-01-02T03:04:05Z"),Instant.parse("2026-01-02T03:19:05Z"),"nonce",List.of(),List.of(),"key",null);
  assertThat(new String(verifier.canonicalBytes(value),java.nio.charset.StandardCharsets.UTF_8)).contains("\"verifiedAt\":\"2026-01-02T03:04:05Z\"").contains("\"expiresAt\":\"2026-01-02T03:19:05Z\"");
 }
 @Test void verifiesSignedCanonicalAttestationAndRejectsCriticalTampering() throws Exception {
  KeyPair pair=KeyPairGenerator.getInstance("Ed25519").generateKeyPair(); CertificationProperties p=new CertificationProperties();
  p.setRunnerId("runner-test");p.setImageDigest("sha256:"+"a".repeat(64));p.setKeyId("test-key");p.setPublicKey(Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()));
  CertificationVerifier verifier=new CertificationVerifier(p,new ObjectMapper()); UUID project=UUID.randomUUID(); String nonce=Base64.getEncoder().encodeToString(new byte[32]);
  Map<String,Object> manifest=Map.of("keywords",List.of(Map.of("arguments",List.of(Map.of("name","path")),"name","Aller a la page EduPilot")),"resources",List.of(Map.of("relativePath","common.robot")));
  Instant now=Instant.now(); RunnerCertification unsigned=new RunnerCertification(project,2,verifier.hash(manifest),"runner-test","1",p.getImageDigest(),now,now.plusSeconds(60),nonce,List.of(new RunnerCertification.Resource("common.robot","a".repeat(64))),List.of(new RunnerCertification.Keyword("Aller a la page EduPilot",true,List.of("path"))),"test-key",null);
  Signature s=Signature.getInstance("Ed25519");s.initSign(pair.getPrivate());s.update(canonical(unsigned));String signature=Base64.getEncoder().encodeToString(s.sign());
  RunnerCertification good=new RunnerCertification(project,2,unsigned.manifestHash(),unsigned.runnerId(),unsigned.verifierVersion(),unsigned.imageDigest(),now,now.plusSeconds(60),nonce,unsigned.resources(),unsigned.keywords(),"test-key",signature);
  verifier.verify(good,project,2,nonce,manifest);
  assertThatThrownBy(()->verifier.verify(new RunnerCertification(project,2,unsigned.manifestHash(),"other","1",p.getImageDigest(),now,now.plusSeconds(60),nonce,unsigned.resources(),unsigned.keywords(),"test-key",signature),project,2,nonce,manifest))
    .isInstanceOfSatisfying(CertificationVerifier.CertificationRejected.class, rejected -> assertThat(rejected.control()).isEqualTo("runnerId"));
  assertThatThrownBy(()->verifier.verify(new RunnerCertification(project,2,unsigned.manifestHash(),"runner-test","1",p.getImageDigest(),now,now.plusSeconds(60),"other",unsigned.resources(),unsigned.keywords(),"test-key",signature),project,2,nonce,manifest)).isInstanceOf(CertificationVerifier.CertificationRejected.class);
  assertThatThrownBy(()->verifier.verify(new RunnerCertification(project,2,unsigned.manifestHash(),"runner-test","1",
          "sha256:eb8a4716904c8cc0cdcde1fbeb8f44f83b760465b1d02f9fc253898829d464e0",now,now.plusSeconds(60),nonce,
          unsigned.resources(),unsigned.keywords(),"test-key",signature),project,2,nonce,manifest))
    .isInstanceOfSatisfying(CertificationVerifier.CertificationRejected.class,
            rejected -> assertThat(rejected.control()).isEqualTo("imageDigest"));
  assertThatThrownBy(()->verifier.verify(new RunnerCertification(project,2,"b".repeat(64),"runner-test","1",p.getImageDigest(),now,now.plusSeconds(60),nonce,unsigned.resources(),unsigned.keywords(),"test-key",signature),project,2,nonce,manifest)).isInstanceOf(CertificationVerifier.CertificationRejected.class);
 }
 private byte[] canonical(RunnerCertification value)throws Exception{return new ObjectMapper().findAndRegisterModules().configure(com.fasterxml.jackson.databind.MapperFeature.SORT_PROPERTIES_ALPHABETICALLY,true).configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS,true).configure(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS,false).writeValueAsBytes(value);}
}
