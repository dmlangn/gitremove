package com.gitmov.model;

public final class GitResult {
    private final int exitCode;
    private final String stdout;
    private final String stderr;
    private final long durationMillis;

    public GitResult(int exitCode, String stdout, String stderr, long durationMillis) {
        this.exitCode = exitCode;
        this.stdout = stdout == null ? "" : stdout;
        this.stderr = stderr == null ? "" : stderr;
        this.durationMillis = durationMillis;
    }

    public int getExitCode() { return exitCode; }
    public String getStdout() { return stdout; }
    public String getStderr() { return stderr; }
    public long getDurationMillis() { return durationMillis; }
    public boolean isSuccess() { return exitCode == 0; }
    public String combinedOutput() {
        if (stdout.isEmpty()) return stderr;
        if (stderr.isEmpty()) return stdout;
        return stdout + System.lineSeparator() + stderr;
    }
}
