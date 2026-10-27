package com.scholarmba.ai.robot.catalog.certification;

public class CertificationException extends RuntimeException {
    public final String code;
    public CertificationException(String code) { super(code); this.code = code; }
    public CertificationException(String code, Throwable cause) { super(code, cause); this.code = code; }
    public CertificationException(String code, String message) { super(message); this.code = code; }
}
