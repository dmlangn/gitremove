package com.gitmov.model;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class BranchWorktree {
    public enum ChangeOperation { MODIFY, DELETE }

    private final RefInfo ref;
    private Path path;
    private RefStatus status;
    private int attempts;
    private RejectionReport rejection;
    private String message;
    private final Set<String> toolModifiedFiles = new LinkedHashSet<String>();
    private final Map<String, ToolWorkingSnapshot> toolWorkingSnapshots = new LinkedHashMap<String, ToolWorkingSnapshot>();
    private final Set<String> toolCommittedFiles = new LinkedHashSet<String>();
    private final Map<String, ToolFileChange> toolFileChanges = new LinkedHashMap<String, ToolFileChange>();
    private String originalCommit;

    public BranchWorktree(RefInfo ref, Path path) {
        this.ref = ref;
        this.path = path;
        this.status = RefStatus.NOT_PROCESSED;
    }

    public RefInfo getRef() { return ref; }
    public synchronized Path getPath() { return path; }
    public synchronized void setPath(Path path) { this.path = path; }
    public synchronized RefStatus getStatus() { return status; }
    public synchronized int getAttempts() { return attempts; }
    public synchronized RejectionReport getRejection() { return rejection; }
    public synchronized String getMessage() { return message == null ? "" : message; }

    public synchronized List<String> getToolModifiedFiles() {
        return Collections.unmodifiableList(new ArrayList<String>(toolModifiedFiles));
    }

    public synchronized void markToolModifiedFile(String path) {
        if (valid(path)) toolModifiedFiles.add(path);
    }

    /** Records content identity without retaining file contents in the Java heap. */
    public synchronized void recordToolWorkingSnapshot(String path, byte[] contents) {
        if (!valid(path)) return;
        if (contents == null) {
            recordToolWorkingSnapshot(path, new ToolWorkingSnapshot(ChangeOperation.DELETE, null, 0L));
        } else {
            recordToolWorkingSnapshot(path, new ToolWorkingSnapshot(ChangeOperation.MODIFY,
                    sha256(contents), contents.length));
        }
    }

    public void recordToolWorkingFile(String path, Path file) throws IOException {
        ToolWorkingSnapshot snapshot = new ToolWorkingSnapshot(ChangeOperation.MODIFY,
                sha256(file), Files.size(file));
        synchronized (this) { recordToolWorkingSnapshot(path, snapshot); }
    }

    public synchronized void recordToolWorkingDeletion(String path) {
        recordToolWorkingSnapshot(path, new ToolWorkingSnapshot(ChangeOperation.DELETE, null, 0L));
    }

    public synchronized void restoreToolWorkingSnapshot(String path, ChangeOperation operation,
                                                        String sha256, long size) {
        if (!valid(path)) return;
        recordToolWorkingSnapshot(path, new ToolWorkingSnapshot(operation, sha256, size));
    }

    private void recordToolWorkingSnapshot(String path, ToolWorkingSnapshot snapshot) {
        toolModifiedFiles.add(path);
        toolWorkingSnapshots.put(path, snapshot);
    }

    public synchronized Map<String, ToolWorkingSnapshot> getToolWorkingSnapshots() {
        return Collections.unmodifiableMap(new LinkedHashMap<String, ToolWorkingSnapshot>(toolWorkingSnapshots));
    }

    public synchronized void setToolModifiedFiles(Iterable<String> paths) {
        toolModifiedFiles.clear();
        if (paths != null) for (String path : paths) if (valid(path)) toolModifiedFiles.add(path);
    }

    public synchronized List<String> getToolCommittedFiles() {
        return Collections.unmodifiableList(new ArrayList<String>(toolCommittedFiles));
    }

    public synchronized List<String> getToolTrackedFiles() {
        Set<String> paths = new LinkedHashSet<String>(toolCommittedFiles);
        paths.addAll(toolModifiedFiles);
        return Collections.unmodifiableList(new ArrayList<String>(paths));
    }

    public synchronized List<String> getToolTrackedDisplayFiles() {
        Set<String> paths = new LinkedHashSet<String>(toolCommittedFiles);
        paths.addAll(toolModifiedFiles);
        List<String> result = new ArrayList<String>();
        for (String path : paths) {
            ChangeOperation operation = operationFor(path);
            result.add((operation == ChangeOperation.DELETE ? "删除: " : "修改: ") + path);
        }
        return Collections.unmodifiableList(result);
    }

    public synchronized ChangeOperation operationFor(String path) {
        ToolWorkingSnapshot pending = toolWorkingSnapshots.get(path);
        if (pending != null) return pending.getOperation();
        ToolFileChange committed = toolFileChanges.get(path);
        return committed == null ? ChangeOperation.MODIFY : committed.getOperation();
    }

    public synchronized void markToolCommittedFiles(Iterable<String> paths) {
        if (paths != null) for (String path : paths) if (valid(path)) toolCommittedFiles.add(path);
    }

    public synchronized void recordToolFileChange(String path, String baseObjectId, String baseMode,
                                                  String modifiedObjectId, String modifiedMode) {
        if (!valid(path)) return;
        ToolFileChange existing = toolFileChanges.get(path);
        String originalId = existing == null ? baseObjectId : existing.baseObjectId;
        String originalMode = existing == null ? baseMode : existing.baseMode;
        if (same(originalId, modifiedObjectId) && same(originalMode, modifiedMode)) {
            toolFileChanges.remove(path);
            toolCommittedFiles.remove(path);
            return;
        }
        toolFileChanges.put(path, new ToolFileChange(originalId, originalMode, modifiedObjectId, modifiedMode));
        toolCommittedFiles.add(path);
    }

    public synchronized Map<String, ToolFileChange> getToolFileChanges() {
        return Collections.unmodifiableMap(new LinkedHashMap<String, ToolFileChange>(toolFileChanges));
    }

    public synchronized void clearToolModifiedFiles() {
        toolModifiedFiles.clear();
        toolWorkingSnapshots.clear();
    }

    public synchronized String getOriginalCommit() { return originalCommit; }
    public synchronized void setOriginalCommit(String originalCommit) {
        if (this.originalCommit == null) this.originalCommit = originalCommit;
    }
    public synchronized void restoreOriginalCommit(String originalCommit) { this.originalCommit = originalCommit; }
    public synchronized void setStatus(RefStatus status) { this.status = status == null ? RefStatus.NOT_PROCESSED : status; }
    public synchronized void incrementAttempts() { attempts++; }
    public synchronized void restoreAttempts(int attempts) { this.attempts = Math.max(0, attempts); }
    public synchronized void setRejection(RejectionReport rejection) { this.rejection = rejection; }
    public synchronized void setMessage(String message) { this.message = message; }
    @Override public String toString() { return ref.getType() + " / " + ref.getName(); }

    private static boolean valid(String path) { return path != null && !path.trim().isEmpty(); }
    private static boolean same(Object a, Object b) { return a == null ? b == null : a.equals(b); }

    private static String sha256(byte[] contents) {
        try { return hex(MessageDigest.getInstance("SHA-256").digest(contents)); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) >= 0) digest.update(buffer, 0, read);
            }
            return hex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] data) {
        StringBuilder result = new StringBuilder(data.length * 2);
        for (byte value : data) result.append(String.format("%02x", value & 0xff));
        return result.toString();
    }

    public static final class ToolWorkingSnapshot {
        private final ChangeOperation operation;
        private final String sha256;
        private final long size;
        public ToolWorkingSnapshot(ChangeOperation operation, String sha256, long size) {
            this.operation = operation == null ? ChangeOperation.MODIFY : operation;
            this.sha256 = sha256;
            this.size = size;
        }
        public ChangeOperation getOperation() { return operation; }
        public String getSha256() { return sha256; }
        public long getSize() { return size; }
    }

    public static final class ToolFileChange {
        private final String baseObjectId;
        private final String baseMode;
        private final String modifiedObjectId;
        private final String modifiedMode;
        public ToolFileChange(String baseObjectId, String baseMode, String modifiedObjectId, String modifiedMode) {
            this.baseObjectId = emptyToNull(baseObjectId);
            this.baseMode = emptyToNull(baseMode);
            this.modifiedObjectId = emptyToNull(modifiedObjectId);
            this.modifiedMode = emptyToNull(modifiedMode);
        }
        public String getBaseObjectId() { return baseObjectId; }
        public String getBaseMode() { return baseMode; }
        public String getModifiedObjectId() { return modifiedObjectId; }
        public String getModifiedMode() { return modifiedMode; }
        public ChangeOperation getOperation() {
            return modifiedObjectId == null ? ChangeOperation.DELETE : ChangeOperation.MODIFY;
        }
        private static String emptyToNull(String value) {
            return value == null || value.trim().isEmpty() ? null : value;
        }
    }
}
