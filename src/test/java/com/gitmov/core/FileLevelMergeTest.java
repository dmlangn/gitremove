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
            Files.write(targetPath.resolve("shared.txt"), "alpha\nbeta\ngamma\ndelta\nepsilon\nzeta-target\neta\n".getBytes(StandardCharsets.UTF_8));
            commit(git, targetPath, "target change");
            BranchWorktree source = new BranchWorktree(new RefInfo("source", sourceBase, RefInfo.Type.BRANCH), sourcePath);
            source.setOriginalCommit(sourceBase); source.recordToolFileChange("shared.txt", base, modified);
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
            Files.write(repo.resolve("shared.txt"), "target\n".getBytes(StandardCharsets.UTF_8));
            BranchWorktree source = new BranchWorktree(new RefInfo("source", baseId, RefInfo.Type.BRANCH), repo);
            source.recordToolFileChange("shared.txt", base, tool);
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
