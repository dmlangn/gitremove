package com.gitmov.core;

import com.gitmov.model.BranchWorktree;
import com.gitmov.model.RefInfo;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.Assert.*;

public class ToolOnlyCommitTest {
    @Test public void commitsManyMegabytesUsingMetadataOnlySnapshots() throws Exception {
        Path root = Files.createTempDirectory("gitmov-large-commit-");
        try {
            Path repo = root.resolve("repo"); Files.createDirectories(repo);
            GitCommandRunner git = new GitCommandRunner();
            assertTrue(git.run(Arrays.asList("init", "-b", "main"), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("config", "user.name", "Test"), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("config", "user.email", "test@example.invalid"), repo, null).isSuccess());
            byte[] contents = new byte[1024 * 1024];
            java.util.Arrays.fill(contents, (byte) 'A');
            for (int i = 0; i < 24; i++) Files.write(repo.resolve("large-" + i + ".bin"), contents);
            assertTrue(git.run(Arrays.asList("add", "."), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("commit", "-m", "initial"), repo, null).isSuccess());
            String original = git.run(Arrays.asList("rev-parse", "HEAD"), repo, null).getStdout().trim();
            java.util.Arrays.fill(contents, (byte) 'B');
            BranchWorktree branch = new BranchWorktree(new RefInfo("main", original, RefInfo.Type.BRANCH), repo);
            branch.setOriginalCommit(original);
            for (int i = 0; i < 24; i++) {
                String path = "large-" + i + ".bin";
                Files.write(repo.resolve(path), contents);
                branch.recordToolWorkingFile(path, repo.resolve(path));
            }
            assertEquals(24, branch.getToolWorkingSnapshots().size());
            assertEquals(1024L * 1024L, branch.getToolWorkingSnapshots().get("large-0.bin").getSize());
            new BranchEditorService(git, new MigrationService()).commit(branch, "large repair", "Test", "test@example.invalid");
            assertEquals(24, branch.getToolFileChanges().size());
            assertTrue(branch.getToolWorkingSnapshots().isEmpty());
        } finally { delete(root); }
    }

    @Test public void commitsOnlyTheSnapshotRecordedByTheEditorTool() throws Exception {
        Path root = Files.createTempDirectory("gitmov-tool-commit-");
        try {
            Path repo = root.resolve("repo"); Files.createDirectories(repo);
            GitCommandRunner git = new GitCommandRunner();
            assertTrue(git.run(Arrays.asList("init", "-b", "main"), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("config", "user.name", "Test"), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("config", "user.email", "test@example.invalid"), repo, null).isSuccess());
            Files.write(repo.resolve("tool.txt"), "before\n".getBytes(StandardCharsets.UTF_8));
            Files.write(repo.resolve("outside.txt"), "committed\n".getBytes(StandardCharsets.UTF_8));
            Files.write(repo.resolve("delete-me.txt"), "remove me\n".getBytes(StandardCharsets.UTF_8));
            for (int i = 0; i < 40; i++) Files.write(repo.resolve("bulk-" + i + ".txt"),
                    ("before-" + i + "\n").getBytes(StandardCharsets.UTF_8));
            assertTrue(git.run(Arrays.asList("add", "."), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("commit", "-m", "initial"), repo, null).isSuccess());
            String original = git.run(Arrays.asList("rev-parse", "HEAD"), repo, null).getStdout().trim();
            byte[] snapshot = "tool version\n".getBytes(StandardCharsets.UTF_8);
            Files.write(repo.resolve("tool.txt"), snapshot);
            Files.write(repo.resolve("outside.txt"), "outside workspace edit\n".getBytes(StandardCharsets.UTF_8));
            Files.delete(repo.resolve("delete-me.txt"));
            BranchWorktree branch = new BranchWorktree(new RefInfo("main", original, RefInfo.Type.BRANCH), repo);
            branch.setOriginalCommit(original);
            branch.recordToolWorkingSnapshot("tool.txt", snapshot);
            for (int i = 0; i < 40; i++) {
                String path = "bulk-" + i + ".txt";
                byte[] contents = ("updated-" + i + "\n").getBytes(StandardCharsets.UTF_8);
                Files.write(repo.resolve(path), contents);
                branch.recordToolWorkingSnapshot(path, contents);
            }
            branch.recordToolWorkingSnapshot("delete-me.txt", null);
            new BranchEditorService(git, new MigrationService()).commit(branch, "tool repair", "Test", "test@example.invalid");
            assertEquals("tool version\r\n", git.run(Arrays.asList("show", "HEAD:tool.txt"), repo, null).getStdout());
            assertEquals("committed\r\n", git.run(Arrays.asList("show", "HEAD:outside.txt"), repo, null).getStdout());
            assertEquals(0, git.run(Arrays.asList("diff", "--cached", "--quiet"), repo, null).getExitCode());
            assertTrue(git.run(Arrays.asList("diff", "--quiet", "--", "outside.txt"), repo, null).getExitCode() == 1);
            assertEquals(42, branch.getToolCommittedFiles().size());
            assertFalse(git.run(Arrays.asList("cat-file", "-e", "HEAD:delete-me.txt"), repo, null).isSuccess());
            assertEquals("updated-39\r\n", git.run(Arrays.asList("show", "HEAD:bulk-39.txt"), repo, null).getStdout());
        } finally { delete(root); }
    }

    @Test public void refusesToCommitWhenAFileChangedAfterToolSaveAndKeepsSnapshot() throws Exception {
        Path root = Files.createTempDirectory("gitmov-stale-snapshot-");
        try {
            Path repo = root.resolve("repo"); Files.createDirectories(repo);
            GitCommandRunner git = new GitCommandRunner();
            assertTrue(git.run(Arrays.asList("init", "-b", "main"), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("config", "user.name", "Test"), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("config", "user.email", "test@example.invalid"), repo, null).isSuccess());
            Files.write(repo.resolve("file.txt"), "initial\n".getBytes(StandardCharsets.UTF_8));
            assertTrue(git.run(Arrays.asList("add", "."), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("commit", "-m", "initial"), repo, null).isSuccess());
            String initial = git.run(Arrays.asList("rev-parse", "HEAD"), repo, null).getStdout().trim();
            byte[] saved = "saved by tool\n".getBytes(StandardCharsets.UTF_8);
            Files.write(repo.resolve("file.txt"), saved);
            BranchWorktree branch = new BranchWorktree(new RefInfo("main", initial, RefInfo.Type.BRANCH), repo);
            branch.setOriginalCommit(initial);
            branch.recordToolWorkingSnapshot("file.txt", saved);
            Files.write(repo.resolve("file.txt"), "later external edit\n".getBytes(StandardCharsets.UTF_8));

            try {
                new BranchEditorService(git, new MigrationService()).commit(branch, "repair", "Test", "test@example.invalid");
                fail("expected stale-snapshot validation to stop commit");
            } catch (java.io.IOException expected) {
                assertTrue(expected.getMessage().contains("重新保存"));
            }
            assertEquals(initial, git.run(Arrays.asList("rev-parse", "HEAD"), repo, null).getStdout().trim());
            assertEquals(Arrays.asList("file.txt"), branch.getToolModifiedFiles());
            assertEquals(saved.length, branch.getToolWorkingSnapshots().get("file.txt").getSize());
            assertEquals(com.gitmov.model.BranchWorktree.ChangeOperation.MODIFY,
                    branch.getToolWorkingSnapshots().get("file.txt").getOperation());
        } finally { delete(root); }
    }

    @Test public void cancellationBeforeCommitKeepsSnapshotsAndDoesNotMoveHead() throws Exception {
        Path root = Files.createTempDirectory("gitmov-cancel-commit-");
        try {
            Path repo = root.resolve("repo"); Files.createDirectories(repo);
            GitCommandRunner git = new GitCommandRunner();
            assertTrue(git.run(Arrays.asList("init", "-b", "main"), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("config", "user.name", "Test"), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("config", "user.email", "test@example.invalid"), repo, null).isSuccess());
            Files.write(repo.resolve("file.txt"), "initial\n".getBytes(StandardCharsets.UTF_8));
            assertTrue(git.run(Arrays.asList("add", "."), repo, null).isSuccess());
            assertTrue(git.run(Arrays.asList("commit", "-m", "initial"), repo, null).isSuccess());
            String initial = git.run(Arrays.asList("rev-parse", "HEAD"), repo, null).getStdout().trim();
            byte[] saved = "saved by tool\n".getBytes(StandardCharsets.UTF_8);
            Files.write(repo.resolve("file.txt"), saved);
            BranchWorktree branch = new BranchWorktree(new RefInfo("main", initial, RefInfo.Type.BRANCH), repo);
            branch.setOriginalCommit(initial);
            branch.recordToolWorkingSnapshot("file.txt", saved);
            try {
                new BranchEditorService(git, new MigrationService()).commit(branch, "repair", "Test", "test@example.invalid",
                        (message, completed, total, cancellable) -> {
                            if ("读取原始版本文件元数据".equals(message)) Thread.currentThread().interrupt();
                        });
                fail("expected cancellation to stop commit");
            } catch (java.io.IOException expected) {
                assertTrue(expected instanceof java.io.InterruptedIOException
                        || expected.getMessage().contains("中断") || Thread.currentThread().isInterrupted());
            } finally {
                Thread.interrupted();
            }
            assertEquals(initial, git.run(Arrays.asList("rev-parse", "HEAD"), repo, null).getStdout().trim());
            assertEquals(Arrays.asList("file.txt"), branch.getToolModifiedFiles());
            assertEquals(saved.length, branch.getToolWorkingSnapshots().get("file.txt").getSize());
        } finally { delete(root); }
    }

    private static void delete(Path path) throws Exception {
        if (Files.isDirectory(path)) try (java.nio.file.DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
            for (Path child : stream) delete(child);
        }
        path.toFile().setWritable(true); Files.deleteIfExists(path);
    }

}
