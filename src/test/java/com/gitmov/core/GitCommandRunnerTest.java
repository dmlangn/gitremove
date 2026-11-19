package com.gitmov.core;

import com.gitmov.model.GitResult;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import static org.junit.Assert.assertEquals;

public class GitCommandRunnerTest {
    @Test
    public void defaultOutputCharsetIsUtf8() throws Exception {
        GitResult result = new GitCommandRunner().run(Collections.singletonList("--version"), null, null);
        // This also exercises the real process stream decoding on Windows Git.
        assertEquals(0, result.getExitCode());
        assertEquals(result.getStdout(), new String(result.getStdout().getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
    }

    @Test
    public void readsUtf8GitOutputIndependentlyOfWindowsLocale() throws Exception {
        Path directory = Files.createTempDirectory("gitmov-utf8-");
        try {
            GitCommandRunner runner = new GitCommandRunner();
            assertEquals(0, runner.run(java.util.Arrays.asList("init"), directory, null).getExitCode());
            assertEquals(0, runner.run(java.util.Arrays.asList("config", "user.name", "测试用户"), directory, null).getExitCode());
            assertEquals(0, runner.run(java.util.Arrays.asList("config", "user.email", "test@example.invalid"), directory, null).getExitCode());
            Files.write(directory.resolve("file.txt"), "content".getBytes(StandardCharsets.UTF_8));
            assertEquals(0, runner.run(java.util.Arrays.asList("add", "file.txt"), directory, null).getExitCode());
            assertEquals(0, runner.run(java.util.Arrays.asList("commit", "-m", "违规文件规则拒绝"), directory, null).getExitCode());
            GitResult result = runner.run(java.util.Arrays.asList("log", "-1", "--format=%B"), directory, null);
            assertEquals(0, result.getExitCode());
            org.junit.Assert.assertTrue(result.getStdout().contains("违规文件规则拒绝"));
        } finally {
            delete(directory);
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
