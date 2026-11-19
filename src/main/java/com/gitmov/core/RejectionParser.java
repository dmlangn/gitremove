package com.gitmov.core;

import com.gitmov.model.GitResult;
import com.gitmov.model.RejectionReport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

public final class RejectionParser {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private RejectionParser() { }

    public static RejectionReport parse(String refName, GitResult result, Path worktree, int attempt) {
        String raw = result == null ? "" : result.combinedOutput();
        List<String> files = listFiles(worktree);
        List<String> candidates = new ArrayList<String>();
        for (String file : files) {
            if (raw.contains(file) || raw.contains(file.replace('/', '\\'))) candidates.add(file);
        }
        if (candidates.isEmpty()) {
            for (String token : WHITESPACE.split(raw)) {
                String normalized = token.replace('\\', '/');
                if (files.contains(normalized) && !candidates.contains(normalized)) candidates.add(normalized);
            }
        }
        return new RejectionReport(refName, result == null ? -1 : result.getExitCode(), raw,
                candidates, attempt);
    }

    public static boolean isRuleRejection(String output) {
        String text = output == null ? "" : output.toLowerCase();
        return text.contains("pre-receive") || text.contains("push rule")
                || text.contains("hook declined") || text.contains("remote rejected")
                || text.contains("secret") || text.contains("forbidden file");
    }

    private static List<String> listFiles(Path worktree) {
        if (worktree == null || !Files.isDirectory(worktree)) return Collections.emptyList();
        List<String> files = new ArrayList<String>();
        try {
            Files.walk(worktree).forEach(path -> {
                if (Files.isRegularFile(path)) {
                    files.add(worktree.relativize(path).toString().replace('\\', '/'));
                }
            });
        } catch (IOException ignored) { }
        return files;
    }
}
