package com.scholarmba.ai.robot.catalog.certification;
public class CertificationException extends RuntimeException { public final String code; public CertificationException(String code){super(code);this.code=code;} public CertificationException(String code,Throwable e){super(code,e);this.code=code;} }
