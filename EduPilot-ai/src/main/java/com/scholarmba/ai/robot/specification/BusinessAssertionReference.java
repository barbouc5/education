package com.scholarmba.ai.robot.specification;

/** Stable reference to an assertion without copying its business content into diagnostics. */
public record BusinessAssertionReference(AssertionScope scope, int index) {
    public BusinessAssertionReference {
        if (scope == null) throw new IllegalArgumentException("Le périmètre d'assertion est obligatoire");
        if (index < 0) throw new IllegalArgumentException("L'index d'assertion doit être positif ou nul");
    }
}
