package com.scholarmba.ai.cleanup;

import java.util.List;

public class DeletionBlockedException extends RuntimeException {
    private final List<String> blockers;
    public DeletionBlockedException(List<String> blockers) { super("Suppression bloquée par des dépendances protégées."); this.blockers = List.copyOf(blockers); }
    public List<String> blockers() { return blockers; }
}
