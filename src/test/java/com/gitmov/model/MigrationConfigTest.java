package com.gitmov.model;

import org.junit.Test;

import java.nio.file.Paths;

import static org.junit.Assert.assertSame;

public class MigrationConfigTest {
    @Test
    public void keepsSourceAndTargetCredentialsSeparate() {
        AuthConfig source = new AuthConfig(AuthConfig.Mode.TOKEN, "source-user", "source-token");
        AuthConfig target = new AuthConfig(AuthConfig.Mode.TOKEN, "target-user", "target-token");
        MigrationConfig config = new MigrationConfig("https://old.example/group/repo", "https://new.example/group/repo",
                source, target, "Migration", "migration@example.invalid", null);
        assertSame(source, config.getSourceAuth());
        assertSame(target, config.getTargetAuth());
    }

    @Test
    public void supportsLocalMirrorWithoutSourceAuth() {
        AuthConfig target = new AuthConfig(AuthConfig.Mode.TOKEN, "target-user", "target-token");
        MigrationConfig config = new MigrationConfig(MigrationConfig.SourceMode.LOCAL_MIRROR, "",
                Paths.get("C:/mirror.git"), "https://new.example/group/repo", null, target,
                "Migration", "migration@example.invalid", null);
        assertSame(MigrationConfig.SourceMode.LOCAL_MIRROR, config.getSourceMode());
        assertSame(target, config.getTargetAuth());
    }
}
