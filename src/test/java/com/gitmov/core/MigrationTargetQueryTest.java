package com.gitmov.core;

import com.gitmov.model.GitResult;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertFalse;

public class MigrationTargetQueryTest {
    @Test public void queriesTargetRemoteFromTheMigrationMirror() throws Exception {
        Path root = Files.createTempDirectory("gitmov-target-query-");
        try {
            Path source = root.resolve("source.git");
            Path target = root.resolve("target.git");
            Path mirror = root.resolve("mirror.git");
            GitCommandRunner git = new GitCommandRunner();
            assertTrue(git.run(Arrays.asList("init", "--bare", source.toString()), root, null).isSuccess());
            assertTrue(git.run(Arrays.asList("init", "--bare", target.toString()), root, null).isSuccess());
            assertTrue(git.run(Arrays.asList("clone", "--mirror", source.toString(), mirror.toString()), root, null).isSuccess());
            assertTrue(git.run(Arrays.asList("--git-dir", mirror.toString(), "remote", "add", "target", target.toString()), root, null).isSuccess());

            GitResult result = git.run(MigrationService.targetReferenceQueryArguments(mirror), root, null);
            assertTrue(result.getExitCode() + ": " + result.combinedOutput(), result.isSuccess());
            assertFalse(result.getStderr().contains("does not appear to be a git repository"));
        } finally {
            delete(root);
        }
    }

    private static void delete(Path path) throws Exception {
        if (Files.isDirectory(path)) try (java.nio.file.DirectoryStream<Path> children = Files.newDirectoryStream(path)) {
            for (Path child : children) delete(child);
        }
        path.toFile().setWritable(true);
        Files.deleteIfExists(path);
    }
}
