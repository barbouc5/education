package com.scholarmba.ai.robot.preview;

public class PreviewException extends RuntimeException {
    private final int status;
    private final String code;
    public PreviewException(int status, String code) { super(code); this.status = status; this.code = code; }
    public int status() { return status; }
    public String code() { return code; }
}
