package com.gitmov.core;

import com.gitmov.model.BranchWorktree;
import com.gitmov.model.RefInfo;
import com.gitmov.model.RefStatus;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.Assert.*;

public class DeletionPropagationTest {
    @Test public void appliesCommittedFileDeletionToMatchingTarget() throws Exception {
        Path root = Files.createTempDirectory("gitmov-delete-file-");
        try {
            GitCommandRunner git = new GitCommandRunner();
            Path sourcePath = root.resolve("source"); Path targetPath = root.resolve("target");
            init(git, sourcePath); init(git, targetPath);
            Files.write(sourcePath.resolve("remove.txt"), "same\n".getBytes(StandardCharsets.UTF_8));
            Files.write(targetPath.resolve("remove.txt"), "same\n".getBytes(StandardCharsets.UTF_8));
            commit(git, sourcePath); commit(git, targetPath);
            String sourceHead = head(git, sourcePath); String targetHead = head(git, targetPath);
            String blob = git.run(Arrays.asList("rev-parse", "HEAD:remove.txt"), sourcePath, null).getStdout().trim();
            BranchWorktree source = branch("source", sourceHead, sourcePath);
            source.recordToolFileChange("remove.txt", blob, "100644", null, null);
            BranchWorktree target = branch("target", targetHead, targetPath);
            BranchEditorService editor = new BranchEditorService(git, new MigrationService());
            BranchEditorService.MergePreview preview = editor.previewMergeFile(target, source, "remove.txt");
            assertNotNull(preview); assertTrue(preview.isDeletion()); assertFalse(preview.hasConflict());
            editor.applyMerge(target, preview, null);
            assertFalse(Files.exists(targetPath.resolve("remove.txt")));
            assertEquals(RefStatus.MODIFIED_PENDING_COMMIT, target.getStatus());
            assertEquals(BranchWorktree.ChangeOperation.DELETE,
                    target.getToolWorkingSnapshots().get("remove.txt").getOperation());
        } finally { delete(root); }
    }

    @Test public void directoryDeletionKeepsTargetOnlyFilesAndDetectsChangedTarget() throws Exception {
        Path root = Files.createTempDirectory("gitmov-delete-dir-");
        try {
            GitCommandRunner git = new GitCommandRunner();
            Path sourcePath = root.resolve("source"); Path targetPath = root.resolve("target");
            init(git, sourcePath); init(git, targetPath);
            Files.createDirectories(sourcePath.resolve("config")); Files.createDirectories(targetPath.resolve("config"));
            Files.write(sourcePath.resolve("config/a.txt"), "a\n".getBytes(StandardCharsets.UTF_8));
            Files.write(sourcePath.resolve("config/b.txt"), "b\n".getBytes(StandardCharsets.UTF_8));
            Files.write(targetPath.resolve("config/a.txt"), "a\n".getBytes(StandardCharsets.UTF_8));
            Files.write(targetPath.resolve("config/b.txt"), "target changed\n".getBytes(StandardCharsets.UTF_8));
            Files.write(targetPath.resolve("config/target-only.txt"), "keep\n".getBytes(StandardCharsets.UTF_8));
            commit(git, sourcePath); commit(git, targetPath);
            String sourceHead = head(git, sourcePath); String targetHead = head(git, targetPath);
            BranchWorktree source = branch("source", sourceHead, sourcePath);
            for (String path : Arrays.asList("config/a.txt", "config/b.txt")) {
                String blob = git.run(Arrays.asList("rev-parse", "HEAD:" + path), sourcePath, null).getStdout().trim();
                source.recordToolFileChange(path, blob, "100644", null, null);
            }
            BranchWorktree target = branch("target", targetHead, targetPath);
            BranchEditorService editor = new BranchEditorService(git, new MigrationService());
            BranchEditorService.MergePreview a = editor.previewMergeFile(target, source, "config/a.txt");
            BranchEditorService.MergePreview b = editor.previewMergeFile(target, source, "config/b.txt");
            assertFalse(a.hasConflict()); assertTrue(b.hasConflict());
            editor.applyMerge(target, a, null);
            assertFalse(Files.exists(targetPath.resolve("config/a.txt")));
            assertTrue(Files.exists(targetPath.resolve("config/b.txt")));
            assertTrue(Files.exists(targetPath.resolve("config/target-only.txt")));
        } finally { delete(root); }
    }

    private static BranchWorktree branch(String name, String head, Path path) {
        BranchWorktree branch = new BranchWorktree(new RefInfo(name, head, RefInfo.Type.BRANCH), path);
        branch.setOriginalCommit(head); return branch;
    }
    private static void init(GitCommandRunner git, Path path) throws Exception {
        Files.createDirectories(path);
        assertTrue(git.run(Arrays.asList("init", "-b", "main"), path, null).isSuccess());
        assertTrue(git.run(Arrays.asList("config", "user.name", "Test"), path, null).isSuccess());
        assertTrue(git.run(Arrays.asList("config", "user.email", "test@example.invalid"), path, null).isSuccess());
    }
    private static void commit(GitCommandRunner git, Path path) {
        assertTrue(git.run(Arrays.asList("add", "."), path, null).isSuccess());
        assertTrue(git.run(Arrays.asList("commit", "-m", "base"), path, null).isSuccess());
    }
    private static String head(GitCommandRunner git, Path path) {
        return git.run(Arrays.asList("rev-parse", "HEAD"), path, null).getStdout().trim();
    }
    private static void delete(Path path) throws Exception {
        if (Files.isDirectory(path)) try (java.nio.file.DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
            for (Path child : stream) delete(child);
        }
        path.toFile().setWritable(true); Files.deleteIfExists(path);
    }
}
