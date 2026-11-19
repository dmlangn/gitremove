package com.gitmov.core;

import com.gitmov.model.AuthConfig;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class CredentialContextTest {
    @Test
    public void defaultsTokenUsernameAndRedactsSecret() throws Exception {
        CredentialContext context = new CredentialContext(new AuthConfig(AuthConfig.Mode.TOKEN, "", "top-secret"));
        try {
            assertEquals("oauth2", new AuthConfig(AuthConfig.Mode.TOKEN, "", "x").gitUsername());
            assertTrue(context.redact("top-secret user") .contains("<redacted>"));
        } finally {
            context.close();
        }
    }
}
