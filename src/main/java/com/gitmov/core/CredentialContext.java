package com.gitmov.core;

import com.gitmov.model.AuthConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.Map;

/** Provides Git credentials through a short-lived askpass helper. */
public final class CredentialContext implements AutoCloseable {
    private final AuthConfig auth;
    private Path directory;
    private Path askpass;
    private Path userFile;
    private Path secretFile;

    public CredentialContext(AuthConfig auth) throws IOException {
        if (auth == null || auth.getSecret().isEmpty()) {
            throw new IOException("未填写认证信息");
        }
        this.auth = auth;
        createFiles();
    }

    private void createFiles() throws IOException {
        directory = Files.createTempDirectory("gitmov-credentials-");
        userFile = directory.resolve("username.txt");
        secretFile = directory.resolve("secret.txt");
        Files.write(userFile, auth.gitUsername().getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW);
        Files.write(secretFile, auth.getSecret().getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW);
        if (isWindows()) {
            askpass = directory.resolve("askpass.cmd");
            String script = "@echo off\r\n"
                    + "set PROMPT=%~1\r\n"
                    + "echo %PROMPT%| findstr /I /C:\"username\" /C:\"user\" >nul\r\n"
                    + "if not errorlevel 1 (type \"%GITMOV_ASKPASS_USER_FILE%\") else (type \"%GITMOV_ASKPASS_SECRET_FILE%\")\r\n";
            Files.write(askpass, script.getBytes(StandardCharsets.US_ASCII),
                    StandardOpenOption.CREATE_NEW);
        } else {
            askpass = directory.resolve("askpass.sh");
            String script = "#!/bin/sh\n"
                    + "case \"$1\" in\n"
                    + "  *[Uu]ser*) cat \"$GITMOV_ASKPASS_USER_FILE\" ;;\n"
                    + "  *) cat \"$GITMOV_ASKPASS_SECRET_FILE\" ;;\n"
                    + "esac\n";
            Files.write(askpass, script.getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
            askpass.toFile().setExecutable(true, true);
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    public Map<String, String> environment() {
        Map<String, String> env = new HashMap<String, String>();
        env.put("GIT_ASKPASS", askpass.toAbsolutePath().toString());
        env.put("SSH_ASKPASS", askpass.toAbsolutePath().toString());
        env.put("GIT_TERMINAL_PROMPT", "0");
        env.put("GITMOV_ASKPASS_USER_FILE", userFile.toAbsolutePath().toString());
        env.put("GITMOV_ASKPASS_SECRET_FILE", secretFile.toAbsolutePath().toString());
        return env;
    }

    public String redact(String value) {
        if (value == null) return "";
        String result = value;
        if (!auth.getSecret().isEmpty()) result = result.replace(auth.getSecret(), "<redacted>");
        if (!auth.getUsername().isEmpty()) result = result.replace(auth.getUsername(), "<user>");
        return result;
    }

    @Override
    public void close() {
        delete(secretFile);
        delete(userFile);
        delete(askpass);
        if (directory != null) {
            try { Files.deleteIfExists(directory); } catch (IOException ignored) { }
        }
    }

    private static void delete(Path path) {
        if (path != null) {
            try { Files.deleteIfExists(path); } catch (IOException ignored) { }
        }
    }
}
