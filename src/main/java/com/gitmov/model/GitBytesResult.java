package com.gitmov.model;

public final class GitBytesResult {
    private final int exitCode;
    private final byte[] stdout;
    private final String stderr;
    public GitBytesResult(int exitCode, byte[] stdout, String stderr) {
        this.exitCode = exitCode;
        this.stdout = stdout == null ? new byte[0] : stdout.clone();
        this.stderr = stderr == null ? "" : stderr;
    }
    public int getExitCode() { return exitCode; }
    public byte[] getStdout() { return stdout.clone(); }
    public String getStderr() { return stderr; }
    public boolean isSuccess() { return exitCode == 0; }
}
