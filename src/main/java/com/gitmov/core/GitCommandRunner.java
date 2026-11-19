package com.gitmov.core;

import com.gitmov.model.GitResult;
import com.gitmov.model.GitBytesResult;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

public final class GitCommandRunner {
    private final Charset outputCharset;

    public GitCommandRunner() {
        // GitLab hook messages are UTF-8 even when the Windows locale is GBK.
        this(StandardCharsets.UTF_8);
    }

    public GitCommandRunner(Charset outputCharset) {
        this.outputCharset = outputCharset == null ? StandardCharsets.UTF_8 : outputCharset;
    }

    public GitResult run(List<String> arguments, Path workingDirectory,
                         CredentialContext credentials) {
        return run(arguments, workingDirectory, credentials, null);
    }

    public GitResult run(List<String> arguments, Path workingDirectory, CredentialContext credentials,
                         Map<String, String> extraEnvironment) {
        List<String> command = new ArrayList<String>();
        command.add("git");
        if (arguments != null) command.addAll(arguments);
        long started = System.currentTimeMillis();
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            if (workingDirectory != null) builder.directory(workingDirectory.toFile());
            builder.redirectErrorStream(false);
            if (credentials != null) builder.environment().putAll(credentials.environment());
            if (extraEnvironment != null) builder.environment().putAll(extraEnvironment);
            process = builder.start();
            StreamCollector stdout = new StreamCollector(process.getInputStream(), outputCharset);
            StreamCollector stderr = new StreamCollector(process.getErrorStream(), outputCharset);
            Thread outThread = new Thread(stdout, "gitmov-git-stdout");
            Thread errThread = new Thread(stderr, "gitmov-git-stderr");
            outThread.start();
            errThread.start();
            int exit = process.waitFor();
            outThread.join();
            errThread.join();
            String out = stdout.value();
            String err = stderr.value();
            if (credentials != null) {
                out = credentials.redact(out);
                err = credentials.redact(err);
            }
            return new GitResult(exit, out, err, System.currentTimeMillis() - started);
        } catch (InterruptedException e) {
            if (process != null) {
                process.destroyForcibly();
                try { process.waitFor(); } catch (InterruptedException ignored) { }
            }
            Thread.currentThread().interrupt();
            return new GitResult(-2, "", "Git 操作被中断", System.currentTimeMillis() - started);
        } catch (IOException e) {
            return new GitResult(-1, "", e.getMessage(), System.currentTimeMillis() - started);
        }
    }

    public GitBytesResult runBytes(List<String> arguments, Path workingDirectory, CredentialContext credentials) {
        return runBytes(arguments, workingDirectory, credentials, null, null);
    }

    public GitBytesResult runBytes(List<String> arguments, Path workingDirectory, CredentialContext credentials, byte[] stdin) {
        return runBytes(arguments, workingDirectory, credentials, null, stdin);
    }

    public GitBytesResult runBytes(List<String> arguments, Path workingDirectory, CredentialContext credentials,
                                   Map<String, String> extraEnvironment, byte[] stdin) {
        List<String> command = new ArrayList<String>();
        command.add("git");
        if (arguments != null) command.addAll(arguments);
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            if (workingDirectory != null) builder.directory(workingDirectory.toFile());
            if (credentials != null) builder.environment().putAll(credentials.environment());
            if (extraEnvironment != null) builder.environment().putAll(extraEnvironment);
            process = builder.start();
            final Process running = process;
            final java.io.ByteArrayOutputStream stdout = new java.io.ByteArrayOutputStream();
            final java.io.ByteArrayOutputStream stderr = new java.io.ByteArrayOutputStream();
            Thread out = new Thread(() -> copy(running.getInputStream(), stdout), "gitmov-git-bytes-out");
            Thread err = new Thread(() -> copy(running.getErrorStream(), stderr), "gitmov-git-bytes-err");
            out.start();
            err.start();
            if (stdin != null) {
                try (java.io.OutputStream input = process.getOutputStream()) { input.write(stdin); }
            } else process.getOutputStream().close();
            int exit = process.waitFor();
            out.join(); err.join();
            String error = new String(stderr.toByteArray(), outputCharset);
            if (credentials != null) error = credentials.redact(error);
            return new GitBytesResult(exit, stdout.toByteArray(), error);
        } catch (InterruptedException e) {
            if (process != null) {
                process.destroyForcibly();
                try { process.waitFor(); } catch (InterruptedException ignored) { }
            }
            Thread.currentThread().interrupt();
            return new GitBytesResult(-2, new byte[0], "Git 操作被中断");
        } catch (IOException e) {
            return new GitBytesResult(-1, new byte[0], e.getMessage());
        }
    }

    private static void copy(InputStream input, java.io.OutputStream output) {
        try (InputStream in = input; java.io.OutputStream out = output) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) out.write(buffer, 0, read);
        } catch (IOException ignored) { }
    }

    private static final class StreamCollector implements Runnable {
        private final InputStream stream;
        private final Charset charset;
        private final StringBuilder value = new StringBuilder();

        private StreamCollector(InputStream stream, Charset charset) {
            this.stream = stream;
            this.charset = charset;
        }

        @Override
        public void run() {
            try {
                BufferedReader reader = new BufferedReader(new InputStreamReader(stream, charset));
                String line;
                while ((line = reader.readLine()) != null) {
                    value.append(line).append(System.lineSeparator());
                }
            } catch (IOException e) {
                value.append(e.getMessage());
            }
        }

        private String value() { return value.toString(); }
    }
}
