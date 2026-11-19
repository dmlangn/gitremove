package com.gitmov.model;

import java.nio.file.Path;

public final class MigrationConfig {
    public enum SourceMode { URL, LOCAL_MIRROR }

    private final SourceMode sourceMode;
    private final String sourceUrl;
    private final Path sourceMirror;
    private final String targetUrl;
    private final AuthConfig sourceAuth;
    private final AuthConfig targetAuth;
    private final String authorName;
    private final String authorEmail;
    private final Path workspace;

    public MigrationConfig(String sourceUrl, String targetUrl, AuthConfig auth,
                           String authorName, String authorEmail, Path workspace) {
        this(sourceUrl, targetUrl, auth, auth, authorName, authorEmail, workspace);
    }

    public MigrationConfig(String sourceUrl, String targetUrl, AuthConfig sourceAuth, AuthConfig targetAuth,
                           String authorName, String authorEmail, Path workspace) {
        this(SourceMode.URL, sourceUrl, null, targetUrl, sourceAuth, targetAuth,
                authorName, authorEmail, workspace);
    }

    public MigrationConfig(SourceMode sourceMode, String sourceUrl, Path sourceMirror, String targetUrl,
                           AuthConfig sourceAuth, AuthConfig targetAuth,
                           String authorName, String authorEmail, Path workspace) {
        this.sourceMode = sourceMode == null ? SourceMode.URL : sourceMode;
        this.sourceUrl = sourceUrl == null ? "" : sourceUrl.trim();
        this.sourceMirror = sourceMirror;
        this.targetUrl = targetUrl == null ? "" : targetUrl.trim();
        this.sourceAuth = sourceAuth;
        this.targetAuth = targetAuth;
        this.authorName = authorName == null ? "" : authorName.trim();
        this.authorEmail = authorEmail == null ? "" : authorEmail.trim();
        this.workspace = workspace;
    }

    public String getSourceUrl() { return sourceUrl; }
    public SourceMode getSourceMode() { return sourceMode; }
    public Path getSourceMirror() { return sourceMirror; }
    public String getTargetUrl() { return targetUrl; }
    /** @deprecated use getSourceAuth() and getTargetAuth(). */
    @Deprecated public AuthConfig getAuth() { return sourceAuth; }
    public AuthConfig getSourceAuth() { return sourceAuth; }
    public AuthConfig getTargetAuth() { return targetAuth; }
    public String getAuthorName() { return authorName; }
    public String getAuthorEmail() { return authorEmail; }
    public Path getWorkspace() { return workspace; }
}
