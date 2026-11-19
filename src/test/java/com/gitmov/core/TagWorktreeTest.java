package com.gitmov.core;

import com.gitmov.model.BranchWorktree;
import com.gitmov.model.RefInfo;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.Assert.assertTrue;

public class TagWorktreeTest {
    @Test
    public void createsDetachedWorktreeForTag() throws Exception {
        Path root = Files.createTempDirectory("gitmov-tag-test-");
        try {
            Path repository = root.resolve("repository");
            Files.createDirectories(repository);
            GitCommandRunner runner = new GitCommandRunner();
            WorkspaceManager manager = new WorkspaceManager(runner);
            manager.createRunDirectory(root.resolve("workspace"));
            Path mirror = manager.getMirror();
            assertTrue(runner.run(Arrays.asList("init"), repository, null).isSuccess());
            assertTrue(runner.run(Arrays.asList("config", "user.name", "Test"), repository, null).isSuccess());
            assertTrue(runner.run(Arrays.asList("config", "user.email", "test@example.invalid"), repository, null).isSuccess());
            Files.write(repository.resolve("file.txt"), "content".getBytes(StandardCharsets.UTF_8));
            assertTrue(runner.run(Arrays.asList("add", "file.txt"), repository, null).isSuccess());
            assertTrue(runner.run(Arrays.asList("commit", "-m", "initial"), repository, null).isSuccess());
            assertTrue(runner.run(Arrays.asList("tag", "v1"), repository, null).isSuccess());
            assertTrue(runner.run(Arrays.asList("clone", "--mirror", repository.toString(), mirror.toString()), root, null).isSuccess());
            String objectId = runner.run(Arrays.asList("--git-dir", mirror.toString(), "rev-parse", "refs/tags/v1"), null, null).getStdout().trim();
            RefInfo tag = new RefInfo("v1", objectId, RefInfo.Type.TAG);
            BranchWorktree worktree = manager.ensureWorktree(tag, null);
            assertTrue(Files.isDirectory(worktree.getPath()));
            assertTrue(runner.run(Arrays.asList("-C", worktree.getPath().toString(), "rev-parse", "--is-inside-work-tree"), null, null).isSuccess());
            Files.write(worktree.getPath().resolve("file.txt"), "repaired".getBytes(StandardCharsets.UTF_8));
            assertTrue(runner.run(Arrays.asList("-C", worktree.getPath().toString(), "config", "user.name", "Test"), null, null).isSuccess());
            assertTrue(runner.run(Arrays.asList("-C", worktree.getPath().toString(), "config", "user.email", "test@example.invalid"), null, null).isSuccess());
            assertTrue(runner.run(Arrays.asList("-C", worktree.getPath().toString(), "add", "file.txt"), null, null).isSuccess());
            assertTrue(runner.run(Arrays.asList("-C", worktree.getPath().toString(), "commit", "-m", "repair"), null, null).isSuccess());
            String repairedId = runner.run(Arrays.asList("-C", worktree.getPath().toString(), "rev-parse", "HEAD"), null, null).getStdout().trim();
            assertTrue(runner.run(Arrays.asList("-C", worktree.getPath().toString(), "tag", "-f", "--", "v1", repairedId), null, null).isSuccess());
            assertTrue(repairedId.equals(runner.run(Arrays.asList("--git-dir", mirror.toString(), "rev-parse", "refs/tags/v1"), null, null).getStdout().trim()));
        } finally {
            delete(root);
        }
    }

    private static void delete(Path path) throws Exception {
        if (Files.isDirectory(path)) {
            try (java.nio.file.DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
                for (Path child : stream) delete(child);
            }
        }
        path.toFile().setWritable(true);
        Files.deleteIfExists(path);
    }
}
