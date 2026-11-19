package com.gitmov.core;

import com.gitmov.model.BranchWorktree;
import com.gitmov.model.MigrationConfig;
import com.gitmov.model.RefInfo;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

public final class WorkspaceManager {
    private final GitCommandRunner runner;
    private Path runRoot;
    private Path mirror;
    private final Map<String, BranchWorktree> worktrees = new HashMap<String, BranchWorktree>();

    public WorkspaceManager(GitCommandRunner runner) {
        this.runner = runner;
    }

    public void createRunDirectory(Path requested) throws IOException {
        Path base = requested;
        if (base == null) base = Paths.get(System.getProperty("user.home"), "gitmov-workspaces");
        Files.createDirectories(base);
        runRoot = base.resolve("run-" + System.currentTimeMillis());
        Files.createDirectories(runRoot);
        mirror = runRoot.resolve("mirror.git");
        Files.createDirectories(runRoot.resolve("worktrees"));
        Files.createDirectories(runRoot.resolve("backups"));
    }

    public Path getRunRoot() { return runRoot; }
    public Path getMirror() { return mirror; }

    public BranchWorktree ensureWorktree(RefInfo ref, CredentialContext credentials) throws IOException {
        String key = key(ref);
        BranchWorktree existing = worktrees.get(key);
        if (existing != null && existing.getPath() != null && Files.isDirectory(existing.getPath())) return existing;
        String safe = safeName(ref.getName());
        Path path = runRoot.resolve("worktrees").resolve(ref.getType().name().toLowerCase() + "-" + safe);
        java.util.List<String> command = new java.util.ArrayList<String>();
        command.add("--git-dir");
        command.add(mirror.toString());
        command.add("worktree");
        command.add("add");
        command.add("--force");
        if (ref.getType() == RefInfo.Type.TAG) command.add("--detach");
        command.add(path.toString());
        command.add(ref.getType() == RefInfo.Type.BRANCH ? ref.getName() : ref.fullRef());
        GitResultCheck check = run(command, credentials);
        if (!check.success) throw new IOException("创建分支工作区失败: " + check.message);
        BranchWorktree result = new BranchWorktree(ref, path);
        worktrees.put(key, result);
        return result;
    }

    public BranchWorktree getWorktree(String branch) { return worktrees.get("BRANCH:" + branch); }

    private static String key(RefInfo ref) {
        return ref.getType().name() + ":" + ref.getName();
    }

    private GitResultCheck run(java.util.List<String> arguments, CredentialContext credentials) {
        com.gitmov.model.GitResult result = runner.run(arguments, null, credentials);
        return new GitResultCheck(result.isSuccess(), result.combinedOutput());
    }

    private static String safeName(String name) {
        String value = name.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (value.length() > 100) value = value.substring(0, 100);
        return value + "-" + Integer.toHexString(name.hashCode());
    }

    private static final class GitResultCheck {
        private final boolean success;
        private final String message;
        private GitResultCheck(boolean success, String message) {
            this.success = success;
            this.message = message;
        }
    }
}
