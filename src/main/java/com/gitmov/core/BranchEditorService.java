package com.gitmov.core;

import com.gitmov.model.BranchWorktree;
import com.gitmov.model.GitResult;
import com.gitmov.model.GitBytesResult;
import com.gitmov.model.RefStatus;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public final class BranchEditorService {
    private final GitCommandRunner runner;
    private final MigrationService migration;

    public BranchEditorService(GitCommandRunner runner, MigrationService migration) {
        this.runner = runner;
        this.migration = migration;
    }

    public List<Path> listChildren(Path directory) throws IOException {
        List<Path> result = new ArrayList<Path>();
        if (directory == null || !Files.isDirectory(directory)) return result;
        try (java.nio.file.DirectoryStream<Path> stream = Files.newDirectoryStream(directory)) {
            for (Path path : stream) result.add(path);
        }
        Collections.sort(result, new Comparator<Path>() {
            @Override public int compare(Path a, Path b) {
                int dir = Boolean.compare(!Files.isDirectory(a), !Files.isDirectory(b));
                return dir != 0 ? dir : a.getFileName().toString().compareToIgnoreCase(b.getFileName().toString());
            }
        });
        return result;
    }

    public boolean isText(Path file) throws IOException {
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return false;
        long size = Files.size(file);
        if (size > 8L * 1024L * 1024L) return false;
        byte[] bytes = Files.readAllBytes(file);
        for (byte value : bytes) if (value == 0) return false;
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes));
            return true;
        } catch (Exception ignored) {
            return true; // Legacy encodings such as GB18030 are still editable with an explicit charset.
        }
    }

    public TextDocument readText(Path file, Charset charset) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        boolean bom = bytes.length >= 3 && (bytes[0] & 0xff) == 0xef
                && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf;
        int offset = bom ? 3 : 0;
        Charset actual = charset == null ? StandardCharsets.UTF_8 : charset;
        return new TextDocument(new String(bytes, offset, bytes.length - offset, actual), actual, bom);
    }

    public void saveText(BranchWorktree branch, Path file, String content,
                         Charset charset, boolean bom) throws IOException {
        ensureInside(branch, file);
        backup(branch, file);
        byte[] body = (content == null ? "" : content).getBytes(charset == null ? StandardCharsets.UTF_8 : charset);
        if (bom && (charset == null || StandardCharsets.UTF_8.equals(charset))) {
            byte[] output = new byte[body.length + 3];
            output[0] = (byte) 0xef; output[1] = (byte) 0xbb; output[2] = (byte) 0xbf;
            System.arraycopy(body, 0, output, 3, body.length);
            body = output;
        }
        Files.write(file, body);
        markChanged(branch, "已保存 " + relative(branch, file));
        branch.recordToolWorkingSnapshot(relative(branch, file), body);
    }

    public void delete(BranchWorktree branch, Path path) throws IOException {
        ensureInside(branch, path);
        if (path.equals(branch.getPath())) throw new IOException("不能删除分支工作区根目录");
        backup(branch, path);
        collectDeletedFiles(branch, path);
        deleteRecursive(path);
        markChanged(branch, "已删除 " + relative(branch, path));
    }

    public String diff(BranchWorktree branch) {
        GitResult result = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(),
                "diff", "--no-ext-diff", "--binary"), null, null);
        return result.combinedOutput();
    }

    public MergePreview previewMergeFile(BranchWorktree target, BranchWorktree source, String path) throws IOException {
        BranchWorktree.ToolFileChange change = source.getToolFileChanges().get(path);
        if (change == null || change.getBase() == null || change.getModified() == null) return null;
        byte[] baseBytes = change.getBase();
        byte[] sourceBytes = change.getModified();
        Path targetFile = target.getPath().resolve(path).normalize();
        ensureInside(target, targetFile);
        GitResult tracked = runner.run(java.util.Arrays.asList("-C", target.getPath().toString(), "cat-file", "-e", "HEAD:" + path), null, null);
        if (!tracked.isSuccess()) return null;
        if (Files.isSymbolicLink(targetFile) || !Files.isRegularFile(targetFile, LinkOption.NOFOLLOW_LINKS)) return null;
        byte[] targetBytes = Files.readAllBytes(targetFile);
        if (containsNul(baseBytes) || containsNul(sourceBytes) || containsNul(targetBytes)) return null;
        Charset encoding = chooseCharset(targetBytes);
        Charset sourceEncoding = chooseCharset(sourceBytes);
        String base = new String(baseBytes, stripBom(baseBytes), baseBytes.length - stripBom(baseBytes), chooseCharset(baseBytes));
        String changed = new String(sourceBytes, stripBom(sourceBytes), sourceBytes.length - stripBom(sourceBytes), sourceEncoding);
        String current = new String(targetBytes, stripBom(targetBytes), targetBytes.length - stripBom(targetBytes), encoding);
        boolean targetBom = stripBom(targetBytes) == 3;
        if (base.equals(changed)) return null;
        String targetLineEnding = current.contains("\r\n") ? "\r\n" : "\n";
        Path tempDir = Files.createTempDirectory("gitmov-merge-");
        try {
            Path currentFile = tempDir.resolve("current.txt");
            Path baseFile = tempDir.resolve("base.txt");
            Path changedFile = tempDir.resolve("changed.txt");
            Files.write(currentFile, normalizeLineEndings(current).getBytes(StandardCharsets.UTF_8));
            Files.write(baseFile, normalizeLineEndings(base).getBytes(StandardCharsets.UTF_8));
            Files.write(changedFile, normalizeLineEndings(changed).getBytes(StandardCharsets.UTF_8));
            GitBytesResult merge = runner.runBytes(java.util.Arrays.asList("merge-file", "-p", currentFile.toString(),
                    baseFile.toString(), changedFile.toString()), null, null);
            if (merge.getExitCode() != 0 && merge.getExitCode() != 1) {
                throw new IOException("三方合并失败 " + path + ": " + merge.getStderr());
            }
            String merged = new String(merge.getStdout(), StandardCharsets.UTF_8).replace("\n", targetLineEnding);
            return new MergePreview(path, base, current, changed, merged, merge.getExitCode() == 1, encoding, targetBom,
                    target, targetFile);
        } finally {
            deleteTemporaryTree(tempDir);
        }
    }

    public void applyMerge(BranchWorktree target, MergePreview preview, String content) throws IOException {
        if (preview == null || preview.target != target) throw new IOException("合入预览无效");
        backup(target, preview.targetFile);
        byte[] bytes = encode(content, preview.charset, preview.targetBom);
        Files.write(preview.targetFile, bytes);
        target.recordToolWorkingSnapshot(preview.path, bytes);
        branchMarkChanged(target, preview.path);
    }

    private static byte[] encode(String content, Charset charset, boolean bom) {
        byte[] body = (content == null ? "" : content).getBytes(charset);
        if (!bom) return body;
        byte[] output = new byte[body.length + 3];
        output[0] = (byte) 0xef; output[1] = (byte) 0xbb; output[2] = (byte) 0xbf;
        System.arraycopy(body, 0, output, 3, body.length);
        return output;
    }

    private void branchMarkChanged(BranchWorktree branch, String path) {
        branch.markToolModifiedFile(path);
        markChanged(branch, "合入工具修改 " + path);
    }

    private static boolean containsNul(byte[] bytes) {
        for (byte value : bytes) if (value == 0) return true;
        return false;
    }

    private static Charset chooseCharset(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes, stripBom(bytes), bytes.length - stripBom(bytes)));
            return StandardCharsets.UTF_8;
        } catch (Exception ignored) {
            return Charset.forName("GB18030");
        }
    }

    private static int stripBom(byte[] bytes) {
        return bytes.length >= 3 && (bytes[0] & 0xff) == 0xef && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf ? 3 : 0;
    }

    private static String normalizeLineEndings(String content) {
        return content.replace("\r\n", "\n").replace('\r', '\n');
    }

    private static void deleteRecursive(Path path) throws IOException {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) try (java.nio.file.DirectoryStream<Path> children = Files.newDirectoryStream(path)) {
            for (Path child : children) deleteRecursive(child);
        }
        Files.deleteIfExists(path);
    }

    public static final class MergePreview {
        private final String path; private final String base; private final String targetContent; private final String sourceContent;
        private final String mergedContent; private final boolean conflict; private final Charset charset; private final boolean targetBom;
        private final BranchWorktree target; private final Path targetFile;
        private MergePreview(String path, String base, String targetContent, String sourceContent, String mergedContent,
                             boolean conflict, Charset charset, boolean targetBom, BranchWorktree target, Path targetFile) {
            this.path = path; this.base = base; this.targetContent = targetContent; this.sourceContent = sourceContent;
            this.mergedContent = mergedContent; this.conflict = conflict; this.charset = charset; this.targetBom = targetBom; this.target = target; this.targetFile = targetFile;
        }
        public String getPath() { return path; } public String getBase() { return base; } public String getTargetContent() { return targetContent; }
        public String getSourceContent() { return sourceContent; } public String getMergedContent() { return mergedContent; } public boolean hasConflict() { return conflict; }
    }

    public void commit(BranchWorktree branch, String message, String authorName, String authorEmail)
            throws IOException {
        commit(branch, message, authorName, authorEmail, null);
    }

    public void commit(BranchWorktree branch, String message, String authorName, String authorEmail,
                       CommitProgressListener progress) throws IOException {
        if (message == null || message.trim().isEmpty()) throw new IOException("提交信息不能为空");
        java.util.Map<String, byte[]> snapshots = branch.getToolWorkingSnapshots();
        List<String> paths = new ArrayList<String>(snapshots.keySet());
        if (paths.isEmpty()) throw new IOException("没有通过工具编辑或删除的文件可提交");
        checkCancelled();
        reportProgress(progress, "检查工作区和暂存区", 0, paths.size(), true);
        verifyToolSnapshots(branch, paths, snapshots);
        GitResult headBefore = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(), "rev-parse", "HEAD"), null, null);
        if (!headBefore.isSuccess()) throw new IOException("读取当前提交失败: " + headBefore.combinedOutput());
        String before = headBefore.getStdout().trim();
        checkCancelled();
        GitResult staged = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(), "diff", "--cached", "--quiet"), null, null);
        if (staged.getExitCode() == 1) throw new IOException("检测到非工具暂存内容。请先自行处理并取消暂存后再提交；为避免混入，本工具未继续提交");
        if (!staged.isSuccess()) throw new IOException("检查暂存区失败: " + staged.combinedOutput());
        String original = branch.getOriginalCommit() == null ? before : branch.getOriginalCommit();
        reportProgress(progress, "批量读取原始版本文件", 0, paths.size(), true);
        RevisionSnapshot base = readRevisionSnapshot(branch, original, paths);
        checkCancelled();
        Path temporaryIndex = Files.createTempFile("gitmov-index-", ".idx");
        Files.deleteIfExists(temporaryIndex);
        java.util.Map<String, String> indexEnvironment = java.util.Collections.singletonMap("GIT_INDEX_FILE", temporaryIndex.toString());
        try {
            checkCancelled();
            GitResult readTree = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(), "read-tree", "HEAD"), null, null, indexEnvironment);
            if (!readTree.isSuccess()) throw new IOException("创建隔离暂存区失败: " + readTree.combinedOutput());
            int completed = 0;
            for (List<String> batch : pathBatches(paths)) {
                checkCancelled();
                List<String> add = new ArrayList<String>();
                add.add("-C"); add.add(branch.getPath().toString()); add.add("add"); add.add("-A"); add.add("--");
                for (String path : batch) add.add(":(literal)" + path);
                GitResult addResult = runner.run(add, null, null, indexEnvironment);
                if (!addResult.isSuccess()) throw new IOException("暂存工具修改失败: " + addResult.combinedOutput());
                completed += batch.size();
                reportProgress(progress, "批量准备文件 " + completed + " / " + paths.size(), completed, paths.size(), true);
            }
            checkCancelled();
            verifyToolSnapshots(branch, paths, snapshots);
            checkCancelled();
            String author = authorName + " <" + authorEmail + ">";
            reportProgress(progress, "正在创建提交（Git hooks 可能需要一些时间）", paths.size(), paths.size(), false);
            GitResult commit = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(),
                    "-c", "user.name=" + authorName, "-c", "user.email=" + authorEmail,
                    "commit", "--author", author, "-m", message), null, null, indexEnvironment);
            if (!commit.isSuccess()) throw new IOException("提交失败: " + commit.combinedOutput());
            GitResult head = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(), "rev-parse", "HEAD"), null, null);
            if (!head.isSuccess()) throw new IOException("读取新提交失败: " + head.combinedOutput());
            String after = head.getStdout().trim();
            if (before.equals(after)) throw new IOException("没有生成新提交；工具记录的文件可能没有实际变化");
            RevisionSnapshot committed = readRevisionSnapshot(branch, after, paths);
            for (String path : paths) branch.recordToolFileChange(path, base.contents.get(path), committed.contents.get(path));
            GitResult resetIndex = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(), "reset", "--mixed", "HEAD"), null, null);
            if (!resetIndex.isSuccess()) throw new IOException("提交成功，但刷新暂存区失败: " + resetIndex.combinedOutput());
            branch.clearToolModifiedFiles();
            if (branch.getRef().getType() == com.gitmov.model.RefInfo.Type.TAG) {
                String commitId = after;
                GitResult tag = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(),
                        "tag", "-f", "--", branch.getRef().getName(), commitId), null, null);
                if (!tag.isSuccess()) throw new IOException("提交成功，但更新本地标签失败: " + tag.combinedOutput());
                branch.setMessage("本地提交完成，标签已指向新提交（原标签签名/注释不保留）");
            } else {
                branch.setMessage("本地提交完成，等待重试");
            }
            branch.setStatus(RefStatus.COMMITTED_PENDING_RETRY);
            reportProgress(progress, "提交完成", paths.size(), paths.size(), false);
        } finally {
            Files.deleteIfExists(temporaryIndex);
        }
    }

    private void verifyToolSnapshots(BranchWorktree branch, List<String> paths,
                                     java.util.Map<String, byte[]> snapshots) throws IOException {
        for (String path : paths) {
            checkCancelled();
            Path file = branch.getPath().resolve(path).normalize();
            ensureInside(branch, file);
            byte[] expected = snapshots.get(path);
            if (expected == null) {
                if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("文件已在工具保存后被其他方式创建，拒绝提交: " + path);
            } else if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    || !java.util.Arrays.equals(expected, Files.readAllBytes(file))) {
                throw new IOException("文件内容已在工具保存后发生变化，请重新保存后再提交: " + path);
            }
        }
    }

    private List<List<String>> pathBatches(List<String> paths) {
        List<List<String>> batches = new ArrayList<List<String>>();
        List<String> batch = new ArrayList<String>();
        int chars = 512;
        for (String path : paths) {
            int nextLength = path.length() + 16;
            if (!batch.isEmpty() && chars + nextLength > 12000) {
                batches.add(batch);
                batch = new ArrayList<String>();
                chars = 512;
            }
            batch.add(path);
            chars += nextLength;
        }
        if (!batch.isEmpty()) batches.add(batch);
        return batches;
    }

    private RevisionSnapshot readRevisionSnapshot(BranchWorktree branch, String revision, List<String> paths) throws IOException {
        checkCancelled();
        GitResult commit = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(),
                "rev-parse", revision + "^{commit}"), null, null);
        checkCancelled();
        if (!commit.isSuccess()) throw new IOException("原始引用没有可读取的提交对象: " + commit.combinedOutput());
        GitBytesResult tree = runner.runBytes(java.util.Arrays.asList("-C", branch.getPath().toString(),
                "ls-tree", "-r", "-z", "--full-tree", commit.getStdout().trim()), null, null);
        checkCancelled();
        if (!tree.isSuccess()) throw new IOException("读取原始提交文件树失败: " + tree.getStderr());
        java.util.Map<String, String> ids = new java.util.LinkedHashMap<String, String>();
        java.util.Map<String, String> modes = new java.util.LinkedHashMap<String, String>();
        byte[] data = tree.getStdout();
        int start = 0;
        for (int end = 0; end <= data.length; end++) {
            if (end != data.length && data[end] != 0) continue;
            if (end > start) {
                String record = new String(data, start, end - start, StandardCharsets.UTF_8);
                int tab = record.indexOf('\t');
                if (tab > 0) {
                    String[] fields = record.substring(0, tab).split(" ");
                    if (fields.length >= 3) {
                        String path = record.substring(tab + 1);
                        ids.put(path, fields[2]);
                        modes.put(path, fields[0]);
                    }
                }
            }
            start = end + 1;
        }
        List<String> foundPaths = new ArrayList<String>();
        List<String> objectIds = new ArrayList<String>();
        for (String path : paths) {
            String id = ids.get(path);
            if (id != null) { foundPaths.add(path); objectIds.add(id); }
        }
        return new RevisionSnapshot(readObjects(branch, foundPaths, objectIds), modes);
    }

    private java.util.Map<String, byte[]> readObjects(BranchWorktree branch, java.util.Map<String, String> objectIds) throws IOException {
        List<String> paths = new ArrayList<String>();
        List<String> ids = new ArrayList<String>();
        for (java.util.Map.Entry<String, String> entry : objectIds.entrySet()) {
            paths.add(entry.getKey());
            ids.add(entry.getValue());
        }
        return readObjects(branch, paths, ids);
    }

    private java.util.Map<String, byte[]> readObjects(BranchWorktree branch, List<String> paths, List<String> objectIds) throws IOException {
        java.util.Map<String, byte[]> result = new java.util.LinkedHashMap<String, byte[]>();
        if (objectIds.isEmpty()) return result;
        checkCancelled();
        java.io.ByteArrayOutputStream request = new java.io.ByteArrayOutputStream();
        for (String id : objectIds) {
            request.write(id.getBytes(StandardCharsets.US_ASCII));
            request.write('\n');
        }
        GitBytesResult batch = runner.runBytes(java.util.Arrays.asList("-C", branch.getPath().toString(), "cat-file", "--batch"),
                null, null, null, request.toByteArray());
        checkCancelled();
        if (!batch.isSuccess()) throw new IOException("批量读取 Git 对象失败: " + batch.getStderr());
        byte[] output = batch.getStdout();
        int cursor = 0;
        for (int i = 0; i < objectIds.size(); i++) {
            int lineEnd = indexOf(output, (byte) '\n', cursor);
            if (lineEnd < 0) throw new IOException("Git 批量对象响应格式错误");
            String header = new String(output, cursor, lineEnd - cursor, StandardCharsets.US_ASCII);
            String[] fields = header.split(" ");
            if (fields.length < 3 || "missing".equals(fields[1])) throw new IOException("Git 对象不存在: " + objectIds.get(i));
            int size;
            try { size = Integer.parseInt(fields[2]); }
            catch (NumberFormatException e) { throw new IOException("Git 对象大小无效: " + header, e); }
            int bodyStart = lineEnd + 1;
            if (size < 0 || bodyStart + size > output.length) throw new IOException("Git 批量对象内容不完整");
            result.put(paths.get(i), java.util.Arrays.copyOfRange(output, bodyStart, bodyStart + size));
            cursor = bodyStart + size;
            if (cursor < output.length && output[cursor] == '\n') cursor++;
        }
        return result;
    }

    private static int indexOf(byte[] data, byte value, int start) {
        for (int i = start; i < data.length; i++) if (data[i] == value) return i;
        return -1;
    }

    private static void checkCancelled() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("提交已取消");
    }

    private static void reportProgress(CommitProgressListener listener, String message, int completed,
                                      int total, boolean cancellable) {
        if (listener != null) listener.onProgress(message, completed, total, cancellable);
    }

    private static final class RevisionSnapshot {
        private final java.util.Map<String, byte[]> contents;
        private final java.util.Map<String, String> modes;
        private RevisionSnapshot(java.util.Map<String, byte[]> contents, java.util.Map<String, String> modes) {
            this.contents = contents;
            this.modes = modes;
        }
    }

    public interface CommitProgressListener {
        void onProgress(String message, int completed, int total, boolean cancellable);
    }

    private String fileMode(BranchWorktree branch, String path) {
        GitResult result = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(), "ls-files", "--stage", "--", path), null, null);
        if (result.isSuccess() && !result.getStdout().trim().isEmpty()) {
            String[] fields = result.getStdout().trim().split("[ \t]+");
            if (fields.length > 0 && ("100644".equals(fields[0]) || "100755".equals(fields[0]))) return fields[0];
        }
        return "100644";
    }

    public String diffCommittedFile(BranchWorktree branch, String path) {
        BranchWorktree.ToolFileChange change = branch.getToolFileChanges().get(path);
        if (change == null) return "没有已提交的工具修改";
        return diffBytes(change.getBase(), change.getModified());
    }

    public String diffToolFile(BranchWorktree branch, String path) {
        if (branch.getToolFileChanges().containsKey(path)) return diffCommittedFile(branch, path);
        GitResult result = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(),
                "diff", "--no-ext-diff", "--binary", "HEAD", "--", path), null, null);
        return result.combinedOutput();
    }

    private byte[] readRevisionFile(BranchWorktree branch, String revision, String path) {
        GitResult resolved = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(), "rev-parse", revision + "^{commit}"), null, null);
        if (!resolved.isSuccess()) return null;
        GitBytesResult result = runner.runBytes(java.util.Arrays.asList("-C", branch.getPath().toString(), "show", resolved.getStdout().trim() + ":" + path), null, null);
        return result.isSuccess() ? result.getStdout() : null;
    }

    private String diffBytes(byte[] base, byte[] modified) {
        try {
            Path directory = Files.createTempDirectory("gitmov-diff-");
            try {
                Path oldFile = directory.resolve("base");
                Path newFile = directory.resolve("tool");
                if (base != null) Files.write(oldFile, base); else Files.createFile(oldFile);
                if (modified != null) Files.write(newFile, modified); else Files.createFile(newFile);
                GitResult result = runner.run(java.util.Arrays.asList("diff", "--no-index", "--no-ext-diff", "--", oldFile.toString(), newFile.toString()), null, null);
                if (result.getExitCode() > 1) return result.getStderr();
                return result.getStdout();
            } finally { deleteTemporaryTree(directory); }
        } catch (IOException e) { return "Diff 生成失败: " + e.getMessage(); }
    }

    private void markChanged(BranchWorktree branch, String message) {
        branch.setStatus(RefStatus.MODIFIED_PENDING_COMMIT);
        branch.setMessage(message);
    }

    private void collectDeletedFiles(BranchWorktree branch, Path path) throws IOException {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            try (java.util.stream.Stream<Path> stream = Files.walk(path)) {
                java.util.Iterator<Path> iterator = stream.iterator();
                while (iterator.hasNext()) {
                    Path item = iterator.next();
                    if (Files.isRegularFile(item, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(item)) branch.recordToolWorkingSnapshot(relative(branch, item), null);
                }
            }
        } else {
            branch.recordToolWorkingSnapshot(relative(branch, path), null);
        }
    }

    private void backup(BranchWorktree branch, Path path) throws IOException {
        Path runRoot = migration == null ? null : migration.getRunRoot();
        Path backupRoot = runRoot == null ? branch.getPath().getParent().resolve("backups") : runRoot.resolve("backups");
        Path root = backupRoot.resolve(
                safeName(branch.getRef().getType().name() + "-" + branch.getRef().getName()));
        Path relative = branch.getPath().relativize(path);
        Path destination = root.resolve(relative.toString());
        if (Files.exists(destination)) return;
        if (Files.isDirectory(path)) {
            try (java.util.stream.Stream<Path> stream = Files.walk(path)) {
                try {
                    stream.forEach(source -> {
                        try {
                            Path target = destination.resolve(path.relativize(source).toString());
                            if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(target);
                            else {
                                Files.createDirectories(target.getParent());
                                Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
                            }
                        } catch (IOException e) {
                            throw new BackupRuntimeException(e);
                        }
                    });
                } catch (BackupRuntimeException e) {
                    throw (IOException) e.getCause();
                }
            }
        } else {
            Files.createDirectories(destination.getParent());
            Files.copy(path, destination, StandardCopyOption.COPY_ATTRIBUTES);
        }
    }

    private static void deleteTemporaryTree(Path path) throws IOException {
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            try (java.nio.file.DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
                for (Path child : stream) deleteTemporaryTree(child);
            }
        }
        Files.deleteIfExists(path);
    }

    private static void ensureInside(BranchWorktree branch, Path path) throws IOException {
        if (branch == null || branch.getPath() == null || path == null) throw new IOException("工作区无效");
        Path root = branch.getPath().toAbsolutePath().normalize();
        Path actual = path.toAbsolutePath().normalize();
        if (!actual.startsWith(root)) throw new IOException("文件不在当前分支工作区内");
        Path cursor = root;
        for (Path segment : root.relativize(actual)) {
            cursor = cursor.resolve(segment);
            if (Files.isSymbolicLink(cursor)) throw new IOException("不支持通过符号链接操作文件: " + cursor);
        }
    }

    private static String relative(BranchWorktree branch, Path path) {
        return branch.getPath().relativize(path).toString().replace('\\', '/');
    }

    private static String safeName(String value) {
        return value.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    public static final class TextDocument {
        private final String content;
        private final Charset charset;
        private final boolean bom;
        public TextDocument(String content, Charset charset, boolean bom) {
            this.content = content; this.charset = charset; this.bom = bom;
        }
        public String getContent() { return content; }
        public Charset getCharset() { return charset; }
        public boolean hasBom() { return bom; }
    }

    private static final class BackupRuntimeException extends RuntimeException {
        private BackupRuntimeException(IOException cause) { super(cause); }
    }
}
