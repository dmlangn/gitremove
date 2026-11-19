package com.gitmov.model;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class BranchWorktree {
    private final RefInfo ref;
    private Path path;
    private RefStatus status;
    private int attempts;
    private RejectionReport rejection;
    private String message;
    private final Set<String> toolModifiedFiles = new LinkedHashSet<String>();
    private final java.util.Map<String, byte[]> toolWorkingSnapshots = new java.util.LinkedHashMap<String, byte[]>();
    private final Set<String> toolCommittedFiles = new LinkedHashSet<String>();
    private final java.util.Map<String, ToolFileChange> toolFileChanges = new java.util.LinkedHashMap<String, ToolFileChange>();
    private String originalCommit;

    public BranchWorktree(RefInfo ref, Path path) {
        this.ref = ref;
        this.path = path;
        this.status = RefStatus.NOT_PROCESSED;
    }

    public RefInfo getRef() { return ref; }
    public Path getPath() { return path; }
    public void setPath(Path path) { this.path = path; }
    public RefStatus getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public RejectionReport getRejection() { return rejection; }
    public String getMessage() { return message == null ? "" : message; }
    public synchronized List<String> getToolModifiedFiles() {
        return Collections.unmodifiableList(new ArrayList<String>(toolModifiedFiles));
    }
    public synchronized void markToolModifiedFile(String path) {
        if (path != null && !path.trim().isEmpty()) toolModifiedFiles.add(path);
    }
    public synchronized void recordToolWorkingSnapshot(String path, byte[] contents) {
        if (path == null || path.trim().isEmpty()) return;
        toolModifiedFiles.add(path);
        toolWorkingSnapshots.put(path, contents == null ? null : contents.clone());
    }
    public synchronized java.util.Map<String, byte[]> getToolWorkingSnapshots() {
        java.util.Map<String, byte[]> copy = new java.util.LinkedHashMap<String, byte[]>();
        for (java.util.Map.Entry<String, byte[]> entry : toolWorkingSnapshots.entrySet()) copy.put(entry.getKey(), entry.getValue() == null ? null : entry.getValue().clone());
        return copy;
    }
    public synchronized void setToolModifiedFiles(Iterable<String> paths) {
        toolModifiedFiles.clear();
        if (paths != null) for (String path : paths) if (path != null && !path.trim().isEmpty()) toolModifiedFiles.add(path);
    }
    public synchronized List<String> getToolCommittedFiles() {
        return Collections.unmodifiableList(new ArrayList<String>(toolCommittedFiles));
    }
    public synchronized List<String> getToolTrackedFiles() {
        Set<String> paths = new LinkedHashSet<String>(toolCommittedFiles);
        paths.addAll(toolModifiedFiles);
        return Collections.unmodifiableList(new ArrayList<String>(paths));
    }
    public synchronized void markToolCommittedFiles(Iterable<String> paths) {
        if (paths != null) for (String path : paths) if (path != null && !path.trim().isEmpty()) toolCommittedFiles.add(path);
    }
    public synchronized void recordToolFileChange(String path, byte[] base, byte[] modified) {
        ToolFileChange existing = toolFileChanges.get(path);
        toolFileChanges.put(path, new ToolFileChange(existing == null ? base : existing.base, modified));
        toolCommittedFiles.add(path);
    }
    public synchronized java.util.Map<String, ToolFileChange> getToolFileChanges() {
        return Collections.unmodifiableMap(new java.util.LinkedHashMap<String, ToolFileChange>(toolFileChanges));
    }
    public synchronized void clearToolModifiedFiles() { toolModifiedFiles.clear(); toolWorkingSnapshots.clear(); }
    public synchronized String getOriginalCommit() { return originalCommit; }
    public synchronized void setOriginalCommit(String originalCommit) { if (this.originalCommit == null) this.originalCommit = originalCommit; }
    public void setStatus(RefStatus status) { this.status = status; }
    public void incrementAttempts() { attempts++; }
    public void setRejection(RejectionReport rejection) { this.rejection = rejection; }
    public void setMessage(String message) { this.message = message; }
    @Override public String toString() { return ref.getType() + " / " + ref.getName(); }

    public static final class ToolFileChange {
        private final byte[] base;
        private final byte[] modified;
        public ToolFileChange(byte[] base, byte[] modified) {
            this.base = base == null ? null : base.clone();
            this.modified = modified == null ? null : modified.clone();
        }
        public byte[] getBase() { return base == null ? null : base.clone(); }
        public byte[] getModified() { return modified == null ? null : modified.clone(); }
    }
}
