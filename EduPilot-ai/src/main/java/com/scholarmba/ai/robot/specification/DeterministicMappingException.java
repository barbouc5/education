package com.scholarmba.ai.robot.specification;

/** Safe, field-oriented refusal from the deterministic structured mapper. */
public final class DeterministicMappingException extends RuntimeException {
    private final String code;
    private final Integer stepIndex;
    private final String parameter;

    public DeterministicMappingException(String code, Integer stepIndex, String parameter) {
        super(code);
        this.code = code;
        this.stepIndex = stepIndex;
        this.parameter = parameter;
    }

    public String code() { return code; }
    public Integer stepIndex() { return stepIndex; }
    public String parameter() { return parameter; }
}
