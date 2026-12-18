package com.financeapp.dto;

import java.util.List;
import java.util.Map;

public record CategorizationResult(
    String category,
    String matchedRule,
    String confidenceSource,
    Double confidence,
    boolean needsConfirmation,
    String mlModelUsed,
    String merchantName,
    List<Map<String, Object>> topAlternatives,
    List<Map<String, Object>> featureContributions
) {
    /**
     * Backward-compatible 3-argument constructor for existing tests and rule callers.
     */
    public CategorizationResult(String category, String matchedRule, String confidenceSource) {
        this(
            category,
            matchedRule,
            confidenceSource,
            "UNASSIGNED".equalsIgnoreCase(confidenceSource) ? 0.0 : ("RULE".equalsIgnoreCase(confidenceSource) ? 0.92 : 1.0),
            "UNASSIGNED".equalsIgnoreCase(confidenceSource),
            null,
            null,
            List.of(),
            List.of()
        );
    }
}
