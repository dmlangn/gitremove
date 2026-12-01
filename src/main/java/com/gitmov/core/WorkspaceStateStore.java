package com.gitmov.core;

import com.gitmov.model.BranchWorktree;
import com.gitmov.model.MigrationConfig;
import com.gitmov.model.RefInfo;
import com.gitmov.model.RefStatus;
import com.gitmov.model.RejectionReport;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Persists recoverable migration state. Credentials are deliberately never serialized. */
public final class WorkspaceStateStore {
    public static final String FILE_NAME = "state.properties";
    private static final String VERSION = "2";

    public void save(Path runRoot, MigrationConfig config, Iterable<BranchWorktree> refs,
                     List<String> events) throws IOException {
        if (runRoot == null || config == null) return;
        Properties values = new Properties();
        values.setProperty("format.version", VERSION);
        put(values, "config.sourceMode", config.getSourceMode().name());
        put(values, "config.sourceUrl", config.getSourceUrl());
        put(values, "config.sourceMirror", config.getSourceMirror() == null ? null : config.getSourceMirror().toString());
        put(values, "config.targetUrl", config.getTargetUrl());
        put(values, "config.authorName", config.getAuthorName());
        put(values, "config.authorEmail", config.getAuthorEmail());
        put(values, "config.workspace", config.getWorkspace() == null ? null : config.getWorkspace().toString());

        int refIndex = 0;
        for (BranchWorktree ref : refs) {
            String prefix = "ref." + refIndex + ".";
            put(values, prefix + "type", ref.getRef().getType().name());
            put(values, prefix + "name", ref.getRef().getName());
            put(values, prefix + "objectId", ref.getRef().getObjectId());
            put(values, prefix + "path", storedPath(runRoot, ref.getPath()));
            put(values, prefix + "status", ref.getStatus().name());
            put(values, prefix + "attempts", Integer.toString(ref.getAttempts()));
            put(values, prefix + "message", ref.getMessage());
            put(values, prefix + "originalCommit", ref.getOriginalCommit());
            RejectionReport rejection = ref.getRejection();
            if (rejection != null) {
                put(values, prefix + "rejection.refName", rejection.getRefName());
                put(values, prefix + "rejection.exitCode", Integer.toString(rejection.getExitCode()));
                put(values, prefix + "rejection.raw", rejection.getRawMessage());
                put(values, prefix + "rejection.attempt", Integer.toString(rejection.getAttempt()));
                put(values, prefix + "rejection.paths.count", Integer.toString(rejection.getCandidatePaths().size()));
                for (int i = 0; i < rejection.getCandidatePaths().size(); i++) {
                    put(values, prefix + "rejection.paths." + i, rejection.getCandidatePaths().get(i));
                }
            }
            int pending = 0;
            for (Map.Entry<String, BranchWorktree.ToolWorkingSnapshot> entry : ref.getToolWorkingSnapshots().entrySet()) {
                String item = prefix + "pending." + pending + ".";
                put(values, item + "path", entry.getKey());
                put(values, item + "operation", entry.getValue().getOperation().name());
                put(values, item + "sha256", entry.getValue().getSha256());
                put(values, item + "size", Long.toString(entry.getValue().getSize()));
                pending++;
            }
            put(values, prefix + "pending.count", Integer.toString(pending));
            int changed = 0;
            for (Map.Entry<String, BranchWorktree.ToolFileChange> entry : ref.getToolFileChanges().entrySet()) {
                String item = prefix + "change." + changed + ".";
                BranchWorktree.ToolFileChange change = entry.getValue();
                put(values, item + "path", entry.getKey());
                put(values, item + "baseObjectId", change.getBaseObjectId());
                put(values, item + "baseMode", change.getBaseMode());
                put(values, item + "modifiedObjectId", change.getModifiedObjectId());
                put(values, item + "modifiedMode", change.getModifiedMode());
                changed++;
            }
            put(values, prefix + "change.count", Integer.toString(changed));
            refIndex++;
        }
        values.setProperty("ref.count", Integer.toString(refIndex));
        List<String> safeEvents = events == null ? Collections.<String>emptyList() : events;
        values.setProperty("event.count", Integer.toString(safeEvents.size()));
        for (int i = 0; i < safeEvents.size(); i++) put(values, "event." + i, safeEvents.get(i));

        Files.createDirectories(runRoot);
        Path state = runRoot.resolve(FILE_NAME);
        Path temporary = runRoot.resolve(FILE_NAME + ".tmp");
        try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            values.store(writer, "gitmov recoverable workspace state - credentials are not stored");
        }
        try {
            Files.move(temporary, state, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temporary, state, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public LoadedState load(Path runRoot) throws IOException {
        Path state = runRoot.resolve(FILE_NAME);
        if (!Files.isRegularFile(state)) {
            throw new IOException("该工作空间没有状态文件，可能由旧版程序生成: " + state);
        }
        Properties values = new Properties();
        try (Reader reader = Files.newBufferedReader(state, StandardCharsets.UTF_8)) { values.load(reader); }
        if (!VERSION.equals(values.getProperty("format.version"))) {
            throw new IOException("不支持的工作空间状态版本: " + values.getProperty("format.version"));
        }
        MigrationConfig.SourceMode sourceMode = parseSourceMode(values.getProperty("config.sourceMode"));
        String sourceUrl = value(values, "config.sourceUrl");
        String sourceMirrorValue = value(values, "config.sourceMirror");
        Path sourceMirror = sourceMirrorValue == null ? null : java.nio.file.Paths.get(sourceMirrorValue);
        StoredConfig config = new StoredConfig(sourceMode, sourceUrl, sourceMirror,
                value(values, "config.targetUrl"), value(values, "config.authorName"),
                value(values, "config.authorEmail"), value(values, "config.workspace"));
        List<BranchWorktree> refs = new ArrayList<BranchWorktree>();
        int count = integer(values, "ref.count", 0);
        for (int i = 0; i < count; i++) {
            String prefix = "ref." + i + ".";
            RefInfo.Type type = RefInfo.Type.valueOf(required(values, prefix + "type"));
            RefInfo info = new RefInfo(required(values, prefix + "name"), required(values, prefix + "objectId"), type);
            String storedPath = value(values, prefix + "path");
            Path path = storedPath == null ? null : resolveStoredPath(runRoot, storedPath);
            BranchWorktree ref = new BranchWorktree(info, path);
            ref.setStatus(parseStatus(values.getProperty(prefix + "status")));
            ref.restoreAttempts(integer(values, prefix + "attempts", 0));
            ref.setMessage(value(values, prefix + "message"));
            ref.restoreOriginalCommit(value(values, prefix + "originalCommit"));
            if (values.getProperty(prefix + "rejection.raw") != null) {
                List<String> paths = new ArrayList<String>();
                int pathsCount = integer(values, prefix + "rejection.paths.count", 0);
                for (int p = 0; p < pathsCount; p++) paths.add(value(values, prefix + "rejection.paths." + p));
                ref.setRejection(new RejectionReport(value(values, prefix + "rejection.refName"),
                        integer(values, prefix + "rejection.exitCode", -1), value(values, prefix + "rejection.raw"),
                        paths, integer(values, prefix + "rejection.attempt", ref.getAttempts())));
            }
            int pending = integer(values, prefix + "pending.count", 0);
            for (int p = 0; p < pending; p++) {
                String item = prefix + "pending." + p + ".";
                ref.restoreToolWorkingSnapshot(required(values, item + "path"),
                        BranchWorktree.ChangeOperation.valueOf(required(values, item + "operation")),
                        value(values, item + "sha256"), longValue(values, item + "size", 0L));
            }
            int changed = integer(values, prefix + "change.count", 0);
            for (int c = 0; c < changed; c++) {
                String item = prefix + "change." + c + ".";
                ref.recordToolFileChange(required(values, item + "path"), value(values, item + "baseObjectId"),
                        value(values, item + "baseMode"), value(values, item + "modifiedObjectId"),
                        value(values, item + "modifiedMode"));
            }
            refs.add(ref);
        }
        List<String> events = new ArrayList<String>();
        int eventCount = integer(values, "event.count", 0);
        for (int i = 0; i < eventCount; i++) events.add(value(values, "event." + i));
        return new LoadedState(config, refs, events);
    }

    private static String storedPath(Path runRoot, Path path) {
        if (path == null) return null;
        Path root = runRoot.toAbsolutePath().normalize();
        Path actual = path.toAbsolutePath().normalize();
        return actual.startsWith(root) ? root.relativize(actual).toString() : actual.toString();
    }

    private static Path resolveStoredPath(Path runRoot, String stored) throws IOException {
        Path candidate = java.nio.file.Paths.get(stored);
        Path resolved = (candidate.isAbsolute() ? candidate : runRoot.resolve(candidate)).toAbsolutePath().normalize();
        if (!resolved.startsWith(runRoot.toAbsolutePath().normalize())) {
            throw new IOException("状态文件中的工作区路径越界: " + stored);
        }
        return resolved;
    }

    private static void put(Properties values, String key, String value) {
        if (value != null) values.setProperty(key, value);
    }
    private static String required(Properties values, String key) throws IOException {
        String result = value(values, key);
        if (result == null) throw new IOException("工作空间状态缺少字段: " + key);
        return result;
    }
    private static String value(Properties values, String key) {
        String value = values.getProperty(key);
        return value == null || value.isEmpty() ? null : value;
    }
    private static int integer(Properties values, String key, int fallback) {
        try { return Integer.parseInt(values.getProperty(key)); } catch (Exception e) { return fallback; }
    }
    private static long longValue(Properties values, String key, long fallback) {
        try { return Long.parseLong(values.getProperty(key)); } catch (Exception e) { return fallback; }
    }
    private static MigrationConfig.SourceMode parseSourceMode(String value) {
        try { return MigrationConfig.SourceMode.valueOf(value); }
        catch (Exception e) { return MigrationConfig.SourceMode.URL; }
    }
    private static RefStatus parseStatus(String value) {
        try { return RefStatus.valueOf(value); } catch (Exception e) { return RefStatus.NOT_PROCESSED; }
    }

    public static final class StoredConfig {
        private final MigrationConfig.SourceMode sourceMode;
        private final String sourceUrl;
        private final Path sourceMirror;
        private final String targetUrl;
        private final String authorName;
        private final String authorEmail;
        private final String workspace;
        public StoredConfig(MigrationConfig.SourceMode sourceMode, String sourceUrl, Path sourceMirror,
                            String targetUrl, String authorName, String authorEmail, String workspace) {
            this.sourceMode = sourceMode; this.sourceUrl = sourceUrl; this.sourceMirror = sourceMirror;
            this.targetUrl = targetUrl; this.authorName = authorName; this.authorEmail = authorEmail; this.workspace = workspace;
        }
        public MigrationConfig.SourceMode getSourceMode() { return sourceMode; }
        public String getSourceUrl() { return sourceUrl == null ? "" : sourceUrl; }
        public Path getSourceMirror() { return sourceMirror; }
        public String getTargetUrl() { return targetUrl == null ? "" : targetUrl; }
        public String getAuthorName() { return authorName == null ? "" : authorName; }
        public String getAuthorEmail() { return authorEmail == null ? "" : authorEmail; }
        public String getWorkspace() { return workspace; }
    }

    public static final class LoadedState {
        private final StoredConfig config;
        private final List<BranchWorktree> refs;
        private final List<String> events;
        public LoadedState(StoredConfig config, List<BranchWorktree> refs, List<String> events) {
            this.config = config; this.refs = refs; this.events = events;
        }
        public StoredConfig getConfig() { return config; }
        public List<BranchWorktree> getRefs() { return Collections.unmodifiableList(refs); }
        public List<String> getEvents() { return Collections.unmodifiableList(events); }
    }
}
