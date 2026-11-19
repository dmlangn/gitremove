package com.gitmov.model;

import java.util.Collections;
import java.util.List;

public final class RejectionReport {
    private final String refName;
    private final int exitCode;
    private final String rawMessage;
    private final List<String> candidatePaths;
    private final int attempt;

    public RejectionReport(String refName, int exitCode, String rawMessage,
                           List<String> candidatePaths, int attempt) {
        this.refName = refName;
        this.exitCode = exitCode;
        this.rawMessage = rawMessage == null ? "" : rawMessage;
        this.candidatePaths = candidatePaths == null
                ? Collections.<String>emptyList() : Collections.unmodifiableList(candidatePaths);
        this.attempt = attempt;
    }

    public String getRefName() { return refName; }
    public int getExitCode() { return exitCode; }
    public String getRawMessage() { return rawMessage; }
    public List<String> getCandidatePaths() { return candidatePaths; }
    public int getAttempt() { return attempt; }
}
