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
import java.util.Map;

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
        branch.recordToolWorkingFile(relative(branch, file), file);
        persistState();
    }

    public void delete(BranchWorktree branch, Path path) throws IOException {
        ensureInside(branch, path);
        if (path.equals(branch.getPath())) throw new IOException("不能删除分支工作区根目录");
        backup(branch, path);
        collectDeletedFiles(branch, path);
        deleteRecursive(path);
        markChanged(branch, "已删除 " + relative(branch, path));
        persistState();
    }

    public String diff(BranchWorktree branch) {
        GitResult result = runner.run(java.util.Arrays.asList("-C", branch.getPath().toString(),
                "diff", "--no-ext-diff", "--binary"), null, null);
        return result.combinedOutput();
    }

    public MergePreview previewMergeFile(BranchWorktree target, BranchWorktree source, String path) throws IOException {
        BranchWorktree.ToolFileChange change = source.getToolFileChanges().get(path);
        if (change == null || change.getBaseObjectId() == null) return null;
        Path targetFile = target.getPath().resolve(path).normalize();
        ensureInside(target, targetFile);
        GitResult tracked = runner.run(java.util.Arrays.asList("-C", target.getPath().toString(), "cat-file", "-e", "HEAD:" + path), null, null);
        if (!tracked.isSuccess()) return null;
        if (Files.isSymbolicLink(targetFile) || !Files.isRegularFile(targetFile, LinkOption.NOFOLLOW_LINKS)) return null;
        GitResult currentHash = runner.run(java.util.Arrays.asList("-C", target.getPath().toString(),
                "hash-object", "--", targetFile.toString()), null, null);
        if (!currentHash.isSuccess()) throw new IOException("读取目标文件标识失败 " + path + ": " + currentHash.combinedOutput());
        boolean targetMatchesBase = change.getBaseObjectId().equals(currentHash.getStdout().trim());
        if (change.getOperation() == BranchWorktree.ChangeOperation.DELETE) {
            return MergePreview.deletion(path, target, targetFile, !targetMatchesBase);
        }
        if (change.getModifiedObjectId() == null
                || change.getBaseObjectId().equals(change.getModifiedObjectId())) return null;
        Path tempDir = Files.createTempDirectory("gitmov-merge-");
        try {
            Path currentFile = tempDir.resolve("current.txt");
            Path baseFile = tempDir.resolve("base.txt");
            Path changedFile = tempDir.resolve("changed.txt");
            streamBlob(source, change.getBaseObjectId(), baseFile);
            streamBlob(source, change.getModifiedObjectId(), changedFile);
            ensureMergeFileSize(targetFile, path);
            ensureMergeFileSize(baseFile, path);
            ensureMergeFileSize(changedFile, path);
            byte[] targetBytes = Files.readAllBytes(targetFile);
            byte[] baseBytes = Files.readAllBytes(baseFile);
            byte[] sourceBytes = Files.readAllBytes(changedFile);
            if (containsNul(baseBytes) || containsNul(sourceBytes) || containsNul(targetBytes)) return null;
            Charset encoding = chooseCharset(targetBytes);
            Charset sourceEncoding = chooseCharset(sourceBytes);
            String base = new String(baseBytes, stripBom(baseBytes), baseBytes.length - stripBom(baseBytes), chooseCharset(baseBytes));
            String changed = new String(sourceBytes, stripBom(sourceBytes), sourceBytes.length - stripBom(sourceBytes), sourceEncoding);
            String current = new String(targetBytes, stripBom(targetBytes), targetBytes.length - stripBom(targetBytes), encoding);
            boolean targetBom = stripBom(targetBytes) == 3;
            String targetLineEnding = current.contains("\r\n") ? "\r\n" : "\n";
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
                    target, targetFile, BranchWorktree.ChangeOperation.MODIFY, null);
        } finally {
            deleteTemporaryTree(tempDir);
        }
    }

    public List<MergePreview> previewMergeFiles(BranchWorktree target, BranchWorktree source,
                                                List<String> paths) throws IOException {
        Map<String, ObjectMetadata> targetTree = new java.util.LinkedHashMap<String, ObjectMetadata>();
        java.util.Set<String> worktreeChanges = new java.util.HashSet<String>();
        for (List<String> batch : pathBatches(paths)) {
            List<String> command = new ArrayList<String>();
            command.add("-C"); command.add(target.getPath().toString()); command.add("ls-tree");
            command.add("-z"); command.add("--full-tree"); command.add("HEAD"); command.add("--");
            for (String path : batch) command.add(":(literal)" + path);
            GitBytesResult tree = runner.runBytes(command, null, null);
            if (!tree.isSuccess()) throw new IOException("批量读取目标分支文件元数据失败: " + tree.getStderr());
            parseTreeMetadata(tree.getStdout(), targetTree);

            List<String> diffCommand = new ArrayList<String>();
            diffCommand.add("-C"); diffCommand.add(target.getPath().toString()); diffCommand.add("diff");
            diffCommand.add("--name-only"); diffCommand.add("-z"); diffCommand.add("HEAD"); diffCommand.add("--");
            for (String path : batch) diffCommand.add(":(literal)" + path);
            GitBytesResult diff = runner.runBytes(diffCommand, null, null);
            if (!diff.isSuccess()) throw new IOException("批量检查目标文件修改失败: " + diff.getStderr());
            for (String changed : zeroSeparatedPaths(diff.getStdout())) worktreeChanges.add(changed);
        }

        List<MergePreview> previews = new ArrayList<MergePreview>();
        for (String path : paths) {
            BranchWorktree.ToolFileChange change = source.getToolFileChanges().get(path);
            ObjectMetadata targetFileMetadata = targetTree.get(path);
            if (change == null || targetFileMetadata == null || change.getBaseObjectId() == null) continue;
            Path file = target.getPath().resolve(path).normalize();
            ensureInside(target, file);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file)) continue;

            if (change.getOperation() == BranchWorktree.ChangeOperation.DELETE) {
                if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) continue;
                boolean changed = !change.getBaseObjectId().equals(targetFileMetadata.objectId)
                        || (worktreeChanges.contains(path)
                        && !targetFileMetadata.objectId.equals(gitBlobId(file, targetFileMetadata.objectId)));
                previews.add(MergePreview.deletion(path, target, file, changed));
                continue;
            }
            if (change.getModifiedObjectId() == null
                    || change.getBaseObjectId().equals(change.getModifiedObjectId())) continue;

            boolean targetMatchesBase = change.getBaseObjectId().equals(targetFileMetadata.objectId)
                    && (!worktreeChanges.contains(path)
                    || targetFileMetadata.objectId.equals(gitBlobId(file, targetFileMetadata.objectId)));
            if (targetMatchesBase) {
                previews.add(MergePreview.directApply(path, target, file, change.getModifiedObjectId()));
            } else {
                MergePreview preview = previewMergeFile(target, source, path);
                if (preview != null) previews.add(preview);
            }
        }
        return previews;
    }

    public void applyMerge(BranchWorktree target, MergePreview preview, String content) throws IOException {
        applyMergeBatch(target, java.util.Collections.singletonList(preview),
                java.util.Collections.singletonList(content));
    }

    public void applyMergeBatch(BranchWorktree target, List<MergePreview> previews,
                                List<String> contents) throws IOException {
        if (previews == null || contents == null || previews.size() != contents.size()) {
            throw new IOException("合入预览和内容数量不一致");
        }
        List<MergePreview> direct = new ArrayList<MergePreview>();
        List<Path> temporary = new ArrayList<Path>();
        List<String> objectIds = new ArrayList<String>();
        List<Path> destinations = new ArrayList<Path>();
        try {
            for (int index = 0; index < previews.size(); index++) {
                MergePreview preview = previews.get(index);
                if (preview == null || preview.target != target) throw new IOException("合入预览无效");
                backup(target, preview.targetFile);
                if (preview.directBlobId != null) {
                    Path parent = preview.targetFile.getParent();
                    Files.createDirectories(parent);
                    Path temp = Files.createTempFile(parent, ".gitmov-apply-", ".tmp");
                    direct.add(preview);
                    temporary.add(temp);
                    objectIds.add(preview.directBlobId);
                    destinations.add(preview.targetFile);
                    continue;
                }
                applyPreview(target, preview, contents.get(index));
            }

            if (!objectIds.isEmpty()) {
                GitResult streamed = runner.runBlobsToFiles(target.getPath(), objectIds, temporary);
                if (!streamed.isSuccess()) throw new IOException("批量应用 Git 文件对象失败: " + streamed.combinedOutput());
                for (int i = 0; i < direct.size(); i++) {
                    MergePreview preview = direct.get(i);
                    Path output = temporary.get(i);
                    try {
                        Files.move(output, destinations.get(i), StandardCopyOption.REPLACE_EXISTING,
                                StandardCopyOption.ATOMIC_MOVE);
                    } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                        Files.move(output, destinations.get(i), StandardCopyOption.REPLACE_EXISTING);
                    }
                    target.recordToolWorkingFile(preview.path, preview.targetFile);
                    branchMarkChanged(target, preview.path);
                }
            }
            persistState();
        } finally {
            for (Path path : temporary) Files.deleteIfExists(path);
        }
    }

    private void applyPreview(BranchWorktree target, MergePreview preview, String content) throws IOException {
        if (preview.isDeletion()) {
            Files.deleteIfExists(preview.targetFile);
            removeEmptyParents(target.getPath(), preview.targetFile.getParent());
            target.recordToolWorkingDeletion(preview.path);
        } else {
            byte[] bytes = encode(content, preview.charset, preview.targetBom);
            Files.write(preview.targetFile, bytes);
            target.recordToolWorkingFile(preview.path, preview.targetFile);
        }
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
        private final BranchWorktree target; private final Path targetFile; private final BranchWorktree.ChangeOperation operation;
        private final String directBlobId;
        private MergePreview(String path, String base, String targetContent, String sourceContent, String mergedContent,
                             boolean conflict, Charset charset, boolean targetBom, BranchWorktree target, Path targetFile,
                             BranchWorktree.ChangeOperation operation, String directBlobId) {
            this.path = path; this.base = base; this.targetContent = targetContent; this.sourceContent = sourceContent;
            this.mergedContent = mergedContent; this.conflict = conflict; this.charset = charset; this.targetBom = targetBom;
            this.target = target; this.targetFile = targetFile; this.operation = operation; this.directBlobId = directBlobId;
        }
        private static MergePreview deletion(String path, BranchWorktree target, Path targetFile, boolean conflict) {
            return new MergePreview(path, "源修改前存在该文件", "目标当前文件", "删除该文件", "", conflict,
                    StandardCharsets.UTF_8, false, target, targetFile, BranchWorktree.ChangeOperation.DELETE, null);
        }
        private static MergePreview directApply(String path, BranchWorktree target, Path targetFile, String blobId) {
            return new MergePreview(path, "", "", "", "", false, StandardCharsets.UTF_8, false,
                    target, targetFile, BranchWorktree.ChangeOperation.MODIFY, blobId);
        }
        public String getPath() { return path; } public String getBase() { return base; } public String getTargetContent() { return targetContent; }
        public String getSourceContent() { return sourceContent; } public String getMergedContent() { return mergedContent; } public boolean hasConflict() { return conflict; }
        public boolean isDeletion() { return operation == BranchWorktree.ChangeOperation.DELETE; }
    }

    public void commit(BranchWorktree branch, String message, String authorName, String authorEmail)
            throws IOException {
        commit(branch, message, authorName, authorEmail, null);
    }

    public void commit(BranchWorktree branch, String message, String authorName, String authorEmail,
                       CommitProgressListener progress) throws IOException {
        if (message == null || message.trim().isEmpty()) throw new IOException("提交信息不能为空");
        java.util.Map<String, BranchWorktree.ToolWorkingSnapshot> snapshots = branch.getToolWorkingSnapshots();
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
        reportProgress(progress, "读取原始版本文件元数据", 0, paths.size(), true);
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
            for (String path : paths) {
                ObjectMetadata oldFile = base.files.get(path);
                ObjectMetadata newFile = committed.files.get(path);
                branch.recordToolFileChange(path,
                        oldFile == null ? null : oldFile.objectId, oldFile == null ? null : oldFile.mode,
                        newFile == null ? null : newFile.objectId, newFile == null ? null : newFile.mode);
            }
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
            persistState();
            reportProgress(progress, "提交完成", paths.size(), paths.size(), false);
        } finally {
            Files.deleteIfExists(temporaryIndex);
        }
    }

    private void verifyToolSnapshots(BranchWorktree branch, List<String> paths,
                                     java.util.Map<String, BranchWorktree.ToolWorkingSnapshot> snapshots) throws IOException {
        for (String path : paths) {
            checkCancelled();
            Path file = branch.getPath().resolve(path).normalize();
            ensureInside(branch, file);
            BranchWorktree.ToolWorkingSnapshot expected = snapshots.get(path);
            if (expected == null || expected.getOperation() == BranchWorktree.ChangeOperation.DELETE) {
                if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("文件已在工具保存后被其他方式创建，拒绝提交: " + path);
            } else if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(file) != expected.getSize()
                    || !expected.getSha256().equals(BranchWorktree.sha256(file))) {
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
        java.util.Map<String, ObjectMetadata> files = new java.util.LinkedHashMap<String, ObjectMetadata>();
        for (List<String> batch : pathBatches(paths)) {
            checkCancelled();
            List<String> command = new ArrayList<String>();
            command.add("-C"); command.add(branch.getPath().toString()); command.add("ls-tree");
            command.add("-z"); command.add("--full-tree"); command.add(commit.getStdout().trim()); command.add("--");
            for (String path : batch) command.add(":(literal)" + path);
            GitBytesResult tree = runner.runBytes(command, null, null);
            if (!tree.isSuccess()) throw new IOException("读取提交文件元数据失败: " + tree.getStderr());
            parseTreeMetadata(tree.getStdout(), files);
        }
        return new RevisionSnapshot(files);
    }

    private static void parseTreeMetadata(byte[] data, java.util.Map<String, ObjectMetadata> files) {
        int start = 0;
        for (int end = 0; end <= data.length; end++) {
            if (end != data.length && data[end] != 0) continue;
            if (end > start) {
                String record = new String(data, start, end - start, StandardCharsets.UTF_8);
                int tab = record.indexOf('\t');
                if (tab > 0) {
                    String[] fields = record.substring(0, tab).split(" ");
                    if (fields.length >= 3) files.put(record.substring(tab + 1),
                            new ObjectMetadata(fields[2], fields[0]));
                }
            }
            start = end + 1;
        }
    }

    private static void checkCancelled() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("提交已取消");
    }

    private static void reportProgress(CommitProgressListener listener, String message, int completed,
                                      int total, boolean cancellable) {
        if (listener != null) listener.onProgress(message, completed, total, cancellable);
    }

    private static final class RevisionSnapshot {
        private final java.util.Map<String, ObjectMetadata> files;
        private RevisionSnapshot(java.util.Map<String, ObjectMetadata> files) { this.files = files; }
    }

    private static final class ObjectMetadata {
        private final String objectId;
        private final String mode;
        private ObjectMetadata(String objectId, String mode) { this.objectId = objectId; this.mode = mode; }
    }

    public interface CommitProgressListener {
        void onProgress(String message, int completed, int total, boolean cancellable);
    }

    public String diffCommittedFile(BranchWorktree branch, String path) {
        BranchWorktree.ToolFileChange change = branch.getToolFileChanges().get(path);
        if (change == null) return "没有已提交的工具修改";
        Path directory = null;
        try {
            directory = Files.createTempDirectory("gitmov-diff-");
            Path oldFile = directory.resolve("base");
            Path newFile = directory.resolve("tool");
            Path output = directory.resolve("diff.txt");
            if (change.getBaseObjectId() == null) Files.createFile(oldFile);
            else streamBlob(branch, change.getBaseObjectId(), oldFile);
            if (change.getModifiedObjectId() == null) Files.createFile(newFile);
            else streamBlob(branch, change.getModifiedObjectId(), newFile);
            GitResult result = runner.runToFile(java.util.Arrays.asList("diff", "--no-index", "--no-ext-diff",
                    "--binary", "--", oldFile.toString(), newFile.toString()), null, null, null, output);
            if (result.getExitCode() > 1) return result.getStderr();
            return readLimitedText(output, 4L * 1024L * 1024L);
        } catch (IOException e) {
            return "Diff 生成失败: " + e.getMessage();
        } finally {
            if (directory != null) try { deleteTemporaryTree(directory); } catch (IOException ignored) { }
        }
    }

    public String diffToolFile(BranchWorktree branch, String path) {
        if (branch.getToolFileChanges().containsKey(path)) return diffCommittedFile(branch, path);
        Path output = null;
        try {
            output = Files.createTempFile("gitmov-working-diff-", ".txt");
            GitResult result = runner.runToFile(java.util.Arrays.asList("-C", branch.getPath().toString(),
                    "diff", "--no-ext-diff", "--binary", "HEAD", "--", ":(literal)" + path),
                    null, null, null, output);
            if (result.getExitCode() > 1) return result.getStderr();
            return readLimitedText(output, 4L * 1024L * 1024L);
        } catch (IOException e) {
            return "Diff 生成失败: " + e.getMessage();
        } finally {
            if (output != null) try { Files.deleteIfExists(output); } catch (IOException ignored) { }
        }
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
                    if (Files.isRegularFile(item, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(item)) branch.recordToolWorkingDeletion(relative(branch, item));
                }
            }
        } else {
            branch.recordToolWorkingDeletion(relative(branch, path));
        }
    }

    private void streamBlob(BranchWorktree branch, String objectId, Path destination) throws IOException {
        GitResult result = runner.runToFile(java.util.Arrays.asList("-C", branch.getPath().toString(),
                "cat-file", "blob", objectId), null, null, null, destination);
        if (!result.isSuccess()) throw new IOException("读取 Git 文件对象失败 " + objectId + ": " + result.getStderr());
    }

    private static String gitBlobId(Path file, String expectedObjectId) throws IOException {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance(
                    expectedObjectId != null && expectedObjectId.length() == 64 ? "SHA-256" : "SHA-1");
            long size = Files.size(file);
            digest.update(("blob " + size + "\0").getBytes(StandardCharsets.US_ASCII));
            try (java.io.InputStream input = Files.newInputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) >= 0) digest.update(buffer, 0, read);
            }
            StringBuilder id = new StringBuilder(40);
            for (byte value : digest.digest()) id.append(String.format("%02x", value & 0xff));
            return id.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> zeroSeparatedPaths(byte[] data) {
        List<String> result = new ArrayList<String>();
        int start = 0;
        for (int i = 0; i <= data.length; i++) {
            if (i != data.length && data[i] != 0) continue;
            if (i > start) result.add(new String(data, start, i - start, StandardCharsets.UTF_8));
            start = i + 1;
        }
        return result;
    }

    private static void ensureMergeFileSize(Path file, String path) throws IOException {
        long limit = 16L * 1024L * 1024L;
        if (Files.size(file) > limit) throw new IOException("文件过大，不能在冲突编辑器中合入（最大 16 MB）: " + path);
    }

    private static String readLimitedText(Path file, long limit) throws IOException {
        long size = Files.size(file);
        int count = (int) Math.min(size, limit);
        byte[] data = new byte[count];
        int offset = 0;
        try (java.io.InputStream input = Files.newInputStream(file)) {
            while (offset < data.length) {
                int read = input.read(data, offset, data.length - offset);
                if (read < 0) break;
                offset += read;
            }
        }
        String text = new String(data, 0, offset, StandardCharsets.UTF_8);
        return size > limit ? text + "\n\n[Diff 过大，仅显示前 4 MB]" : text;
    }

    private static void removeEmptyParents(Path root, Path directory) throws IOException {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path current = directory == null ? null : directory.toAbsolutePath().normalize();
        while (current != null && !current.equals(normalizedRoot) && current.startsWith(normalizedRoot)) {
            try (java.nio.file.DirectoryStream<Path> children = Files.newDirectoryStream(current)) {
                if (children.iterator().hasNext()) break;
            }
            Files.deleteIfExists(current);
            current = current.getParent();
        }
    }

    private void persistState() throws IOException {
        if (migration != null) migration.saveWorkspaceState();
    }

    private void backup(BranchWorktree branch, Path path) throws IOException {
        Path runRoot = migration == null ? null : migration.getRunRoot();
        Path backupRoot = runRoot == null ? branch.getPath().getParent().resolve("backups") : runRoot.resolve("backups");
        Path root = backupRoot.resolve(
                safeName(branch.getRef().getType().name() + "-" + branch.getRef().getName()));
        Path relative = branch.getPath().relativize(path);
        Path destination = root.resolve(relative.toString());
        if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && Files.exists(destination)) return;
        if (Files.isDirectory(path)) {
            try (java.util.stream.Stream<Path> stream = Files.walk(path)) {
                try {
                    stream.forEach(source -> {
                        try {
                            Path target = destination.resolve(path.relativize(source).toString());
                            if (Files.isDirectory(source, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(target);
                            else {
                                Files.createDirectories(target.getParent());
                                if (!Files.exists(target)) Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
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
