package com.gitmov.core;

import com.gitmov.model.GitResult;
import com.gitmov.model.RejectionReport;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RejectionParserTest {
    @Test
    public void extractsMentionedExistingPath() throws Exception {
        Path root = Files.createTempDirectory("gitmov-test-");
        try {
            Path file = root.resolve("secrets.txt");
            Files.write(file, "token".getBytes(StandardCharsets.UTF_8));
            GitResult result = new GitResult(1, "", "remote: push rule rejected secrets.txt", 1);
            RejectionReport report = RejectionParser.parse("main", result, root, 2);
            assertEquals(2, report.getAttempt());
            assertTrue(report.getCandidatePaths().contains("secrets.txt"));
            assertTrue(RejectionParser.isRuleRejection(report.getRawMessage()));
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
        Files.deleteIfExists(path);
    }
}
