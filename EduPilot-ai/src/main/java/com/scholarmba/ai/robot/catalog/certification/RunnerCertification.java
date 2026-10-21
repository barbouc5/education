package com.scholarmba.ai.robot.catalog.certification;
import java.time.Instant; import java.util.*;
public record RunnerCertification(UUID projectId,long configurationVersion,String manifestHash,String runnerId,String verifierVersion,String imageDigest,Instant verifiedAt,Instant expiresAt,String nonce,List<Resource> resources,List<Keyword> keywords,String keyId,String signature){
 public record Resource(String relativePath,String sha256){} public record Keyword(String name,boolean found,List<String> arguments){}
}
