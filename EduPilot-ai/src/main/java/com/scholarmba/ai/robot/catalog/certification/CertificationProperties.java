package com.scholarmba.ai.robot.catalog.certification;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.nio.file.Path;
@Component @ConfigurationProperties(prefix="edupilot.robot.certification")
public class CertificationProperties {
 private String runnerId=""; private String imageDigest=""; private String keyId=""; private String publicKey=""; private Path publicKeyFile;
 public String getRunnerId(){return runnerId;} public void setRunnerId(String v){runnerId=v;}
 public String getImageDigest(){return imageDigest;} public void setImageDigest(String v){imageDigest=v;}
 public String getKeyId(){return keyId;} public void setKeyId(String v){keyId=v;}
 public String getPublicKey(){return publicKey;} public void setPublicKey(String v){publicKey=v;}
 public Path getPublicKeyFile(){return publicKeyFile;} public void setPublicKeyFile(Path v){publicKeyFile=v;}
}
