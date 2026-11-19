package com.gitmov.model;

public final class AuthConfig {
    public enum Mode { TOKEN, USER_PASSWORD }

    private final Mode mode;
    private final String username;
    private final String secret;

    public AuthConfig(Mode mode, String username, String secret) {
        this.mode = mode == null ? Mode.TOKEN : mode;
        this.username = username == null ? "" : username;
        this.secret = secret == null ? "" : secret;
    }

    public Mode getMode() { return mode; }
    public String getUsername() { return username; }
    public String getSecret() { return secret; }

    public String gitUsername() {
        return mode == Mode.TOKEN && username.trim().isEmpty() ? "oauth2" : username;
    }
}
