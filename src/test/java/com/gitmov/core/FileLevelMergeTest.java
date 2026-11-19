package com.gitmov.core;

import com.gitmov.model.BranchWorktree;
import com.gitmov.model.RefInfo;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import static org.junit.Assert.*;

public class FileLevelMergeTest {
    @Test public void batchFastPathStreamsIdenticalBaseFilesWithoutThreeWayMerge() throws Exception {
        Path root = Files.createTempDirectory("gitmov-batch-fast-merge-");
        try {
            GitCommandRunner git = new GitCommandRunner();
            Path sourcePath = root.resolve("source"); Path targetPath = root.resolve("target");
            Files.createDirectories(sourcePath); Files.createDirectories(targetPath);
            init(git, sourcePath); init(git, targetPath);
            byte[] baseBytes = "before\n".getBytes(StandardCharsets.UTF_8);
            Files.write(sourcePath.resolve("large.txt"), baseBytes);
            Files.write(targetPath.resolve("large.txt"), baseBytes);
            commit(git, sourcePath, "base"); commit(git, targetPath, "base");
            String sourceBase = git.run(Arrays.asList("rev-parse", "HEAD"), sourcePath, null).getStdout().trim();
            String targetBase = git.run(Arrays.asList("rev-parse", "HEAD"), targetPath, null).getStdout().trim();
            String baseBlob = git.run(Arrays.asList("rev-parse", "HEAD:large.txt"), sourcePath, null).getStdout().trim();
            byte[] modified = "after\n".getBytes(StandardCharsets.UTF_8);
            Files.write(sourcePath.resolve("large.txt"), modified);
            commit(git, sourcePath, "tool edit");
            String modifiedBlob = git.run(Arrays.asList("rev-parse", "HEAD:large.txt"), sourcePath, null).getStdout().trim();
            assertTrue(git.runBytes(Arrays.asList("hash-object", "-w", "--stdin"), targetPath, null, modified).isSuccess());

            BranchWorktree source = new BranchWorktree(new RefInfo("source", sourceBase, RefInfo.Type.BRANCH), sourcePath);
            source.recordToolFileChange("large.txt", baseBlob, "100644", modifiedBlob, "100644");
            BranchWorktree target = new BranchWorktree(new RefInfo("target", targetBase, RefInfo.Type.BRANCH), targetPath);
            BranchEditorService editor = new BranchEditorService(git, new MigrationService());
            java.util.List<BranchEditorService.MergePreview> previews = editor.previewMergeFiles(target, source,
                    Arrays.asList("large.txt"));
            assertEquals(1, previews.size());
            assertFalse(previews.get(0).hasConflict());
            editor.applyMergeBatch(target, previews, Arrays.asList(""));
            assertArrayEquals(modified, Files.readAllBytes(targetPath.resolve("large.txt")));
            assertEquals(Arrays.asList("large.txt"), target.getToolModifiedFiles());
        } finally { delete(root); }
    }

    @Test public void threeWayMergeUsesOnlyToolCommittedFileChange() throws Exception {
        Path root = Files.createTempDirectory("gitmov-file-merge-");
        try {
            GitCommandRunner git = new GitCommandRunner();
            Path sourcePath = root.resolve("source"); Path targetPath = root.resolve("target");
            Files.createDirectories(sourcePath); Files.createDirectories(targetPath);
            init(git, sourcePath); init(git, targetPath);
            Files.write(sourcePath.resolve("shared.txt"), "alpha\nbeta\ngamma\ndelta\nepsilon\nzeta\neta\n".getBytes(StandardCharsets.UTF_8));
            Files.write(sourcePath.resolve("source-only.txt"), "present\n".getBytes(StandardCharsets.UTF_8));
            commit(git, sourcePath, "base");
            String sourceBase = git.run(Arrays.asList("rev-parse", "HEAD"), sourcePath, null).getStdout().trim();
            Files.copy(sourcePath.resolve("shared.txt"), targetPath.resolve("shared.txt"));
            commit(git, targetPath, "target base");
            String targetBase = git.run(Arrays.asList("rev-parse", "HEAD"), targetPath, null).getStdout().trim();
            byte[] base = Files.readAllBytes(sourcePath.resolve("shared.txt"));
            byte[] modified = "alpha\nbeta-tool\ngamma\ndelta\nepsilon\nzeta\neta\n".getBytes(StandardCharsets.UTF_8);
            Files.write(sourcePath.resolve("shared.txt"), modified); commit(git, sourcePath, "source change");
            String modifiedId = git.run(Arrays.asList("rev-parse", "HEAD:shared.txt"), sourcePath, null).getStdout().trim();
            String baseObjectId = git.run(Arrays.asList("rev-parse", sourceBase + ":shared.txt"), sourcePath, null).getStdout().trim();
            Files.write(targetPath.resolve("shared.txt"), "alpha\nbeta\ngamma\ndelta\nepsilon\nzeta-target\neta\n".getBytes(StandardCharsets.UTF_8));
            commit(git, targetPath, "target change");
            BranchWorktree source = new BranchWorktree(new RefInfo("source", sourceBase, RefInfo.Type.BRANCH), sourcePath);
            source.setOriginalCommit(sourceBase); source.recordToolFileChange("shared.txt", baseObjectId, "100644", modifiedId, "100644");
            BranchWorktree target = new BranchWorktree(new RefInfo("target", targetBase, RefInfo.Type.BRANCH), targetPath);
            target.setOriginalCommit(targetBase);
            BranchEditorService editor = new BranchEditorService(git, new MigrationService());
            BranchEditorService.MergePreview preview = editor.previewMergeFile(target, source, "shared.txt");
            assertNotNull(preview); assertFalse(preview.getMergedContent(), preview.hasConflict());
            editor.applyMerge(target, preview, preview.getMergedContent());
            assertEquals("alpha\nbeta-tool\ngamma\ndelta\nepsilon\nzeta-target\neta\n", new String(Files.readAllBytes(targetPath.resolve("shared.txt")), StandardCharsets.UTF_8));
            assertEquals(Arrays.asList("shared.txt"), target.getToolModifiedFiles());
            assertNull(editor.previewMergeFile(target, source, "source-only.txt"));
        } finally { delete(root); }
    }

    @Test public void overlappingEditsAreReturnedAsEditableConflictMarkers() throws Exception {
        Path root = Files.createTempDirectory("gitmov-conflict-");
        try {
            GitCommandRunner git = new GitCommandRunner(); Path repo = root.resolve("repo"); Files.createDirectories(repo); init(git, repo);
            Files.write(repo.resolve("shared.txt"), "line\n".getBytes(StandardCharsets.UTF_8)); commit(git, repo, "base");
            String baseId = git.run(Arrays.asList("rev-parse", "HEAD"), repo, null).getStdout().trim();
            byte[] base = "line\n".getBytes(StandardCharsets.UTF_8);
            byte[] tool = "tool\n".getBytes(StandardCharsets.UTF_8);
            Path toolFile = root.resolve("tool.txt"); Files.write(toolFile, tool);
            String toolId = git.run(Arrays.asList("hash-object", "-w", toolFile.toString()), repo, null).getStdout().trim();
            String baseObjectId = git.run(Arrays.asList("rev-parse", baseId + ":shared.txt"), repo, null).getStdout().trim();
            Files.write(repo.resolve("shared.txt"), "target\n".getBytes(StandardCharsets.UTF_8));
            BranchWorktree source = new BranchWorktree(new RefInfo("source", baseId, RefInfo.Type.BRANCH), repo);
            source.recordToolFileChange("shared.txt", baseObjectId, "100644", toolId, "100644");
            BranchWorktree target = new BranchWorktree(new RefInfo("target", baseId, RefInfo.Type.BRANCH), repo);
            BranchEditorService.MergePreview preview = new BranchEditorService(git, new MigrationService()).previewMergeFile(target, source, "shared.txt");
            assertNotNull(preview); assertTrue(preview.hasConflict());
            assertTrue(preview.getMergedContent().contains("<<<<<<<"));
            assertTrue(preview.getBase().contains("line"));
        } finally { delete(root); }
    }

    private static void init(GitCommandRunner git, Path path) throws Exception {
        assertTrue(git.run(Arrays.asList("init", "-b", "main"), path, null).isSuccess());
        assertTrue(git.run(Arrays.asList("config", "user.name", "Test"), path, null).isSuccess());
        assertTrue(git.run(Arrays.asList("config", "user.email", "test@example.invalid"), path, null).isSuccess());
    }
    private static void commit(GitCommandRunner git, Path path, String message) throws Exception {
        assertTrue(git.run(Arrays.asList("add", "."), path, null).isSuccess());
        assertTrue(git.run(Arrays.asList("commit", "-m", message), path, null).isSuccess());
    }
    private static void delete(Path path) throws Exception {
        if (Files.isDirectory(path)) try (java.nio.file.DirectoryStream<Path> stream = Files.newDirectoryStream(path)) { for (Path child : stream) delete(child); }
        path.toFile().setWritable(true); Files.deleteIfExists(path);
    }
}
