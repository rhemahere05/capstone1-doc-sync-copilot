package com.example.docsync;

public final class SafeReporter {
    public String report(Outcome outcome) {
        return switch (outcome) {
            case NOT_FOUND -> "Not Found / inaccessible";
            default -> outcome.name();
        };
    }
}
