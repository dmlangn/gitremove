package com.gitmov.core;

import com.gitmov.model.BranchWorktree;
import com.gitmov.model.GitResult;
import com.gitmov.model.MigrationConfig;
import com.gitmov.model.MigrationReport;
import com.gitmov.model.RefInfo;
import com.gitmov.model.RefStatus;
import com.gitmov.model.RejectionReport;
import com.gitmov.model.MigrationConfig.SourceMode;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class MigrationService implements AutoCloseable {
    private final GitCommandRunner runner;
    private final WorkspaceManager workspaceManager;
    private final MigrationReport report = new MigrationReport();
    private final Map<String, BranchWorktree> refs = new LinkedHashMap<String, BranchWorktree>();
    private MigrationEventListener listener;
    private MigrationConfig config;
    private CredentialContext sourceCredentials;
    private CredentialContext targetCredentials;
    private Path runRoot;

    public MigrationService() {
        this(new GitCommandRunner());
    }

    public MigrationService(GitCommandRunner runner) {
        this.runner = runner;
        this.workspaceManager = new WorkspaceManager(runner);
    }

    public void setListener(MigrationEventListener listener) { this.listener = listener; }
    public MigrationReport getReport() { return report; }
    public Path getRunRoot() { return runRoot; }
    public Map<String, BranchWorktree> getRefs() {
        return Collections.unmodifiableMap(refs);
    }
    public BranchWorktree getRef(String key) { return refs.get(key); }
    /** @deprecated use the explicit source/target accessors. */
    @Deprecated public CredentialContext getCredentials() { return targetCredentials; }
    public CredentialContext getSourceCredentials() { return sourceCredentials; }
    public CredentialContext getTargetCredentials() { return targetCredentials; }
    public MigrationConfig getConfig() { return config; }
    public void clearReportEvents() { report.clearEvents(); }

    public synchronized void prepare(MigrationConfig config) throws IOException {
        closeCredentials();
        this.config = config;
        boolean localMirror = config.getSourceMode() == SourceMode.LOCAL_MIRROR;
        String source = localMirror ? "" : GitUrlParser.normalize(config.getSourceUrl());
        String target = GitUrlParser.normalize(config.getTargetUrl());
        try {
            if (!localMirror) sourceCredentials = new CredentialContext(config.getSourceAuth());
            targetCredentials = new CredentialContext(config.getTargetAuth());
        } catch (IOException e) {
            closeCredentials();
            throw e;
        }
        log("检查 Git 客户端和仓库连接");
        GitResult version = runner.run(Collections.singletonList("--version"), null, null);
        if (!version.isSuccess()) throw new IOException("Git 不可用: " + version.getStderr());
        if (localMirror) {
            validateLocalMirror(config.getSourceMirror());
            log("使用本地 mirror: " + config.getSourceMirror());
        } else {
            requireSuccess(runner.run(java.util.Arrays.asList("ls-remote", source), null, sourceCredentials), "无法访问源仓库");
        }
        requireSuccess(runner.run(java.util.Arrays.asList("ls-remote", target), null, targetCredentials), "无法访问目标仓库");
        workspaceManager.createRunDirectory(config.getWorkspace());
        runRoot = workspaceManager.getRunRoot();
        log("创建镜像工作区: " + runRoot);
        String cloneSource = localMirror ? config.getSourceMirror().toAbsolutePath().toString() : source;
        GitResult clone = runner.run(java.util.Arrays.asList("clone", "--mirror", cloneSource,
                workspaceManager.getMirror().toString()), runRoot.getParent(), sourceCredentials);
        requireSuccess(clone, "镜像克隆失败");
        GitResult remote = runner.run(java.util.Arrays.asList("--git-dir", workspaceManager.getMirror().toString(),
                "remote", "add", "target", target), null, null);
        requireSuccess(remote, "配置目标远程仓库失败");
        GitResult refsResult = runner.run(java.util.Arrays.asList("--git-dir", workspaceManager.getMirror().toString(),
                "for-each-ref", "--format=%(objectname) %(refname)", "refs/heads", "refs/tags"), null, null);
        requireSuccess(refsResult, "读取源仓库引用失败");
        refs.clear();
        for (RefInfo ref : RefParser.localRefs(refsResult.getStdout())) {
            BranchWorktree state = new BranchWorktree(ref, null);
            state.setOriginalCommit(ref.getObjectId());
            refs.put(key(ref), state);
        }
        log("发现 " + refs.size() + " 个分支/标签");
    }

    private void validateLocalMirror(Path mirror) throws IOException {
        if (mirror == null || !java.nio.file.Files.isDirectory(mirror)) {
            throw new IOException("本地 mirror 目录不存在: " + mirror);
        }
        GitResult result = runner.run(java.util.Arrays.asList("--git-dir", mirror.toAbsolutePath().toString(),
                "rev-parse", "--is-bare-repository"), null, null);
        if (!result.isSuccess() || !"true".equalsIgnoreCase(result.getStdout().trim())) {
            throw new IOException("选择的目录不是 Git bare mirror: " + mirror);
        }
    }

    public void migrateAll() {
        for (BranchWorktree ref : new ArrayList<BranchWorktree>(refs.values())) {
            push(ref);
        }
    }

    public void retry(BranchWorktree ref) {
        if (ref == null) return;
        if (ref.getStatus() == RefStatus.MODIFIED_PENDING_COMMIT) {
            ref.setMessage("请先提交本地修改，再重试推送");
            update(ref);
            return;
        }
        push(ref);
    }

    public BranchWorktree ensureWorktree(BranchWorktree ref) throws IOException {
        if (ref == null) {
            throw new IOException("引用无效");
        }
        BranchWorktree actual = workspaceManager.ensureWorktree(ref.getRef(), null);
        ref.setPath(actual.getPath());
        return ref;
    }

    public List<BranchWorktree> listRefs() { return Collections.unmodifiableList(new ArrayList<BranchWorktree>(refs.values())); }
    public String getDefaultBranchName() {
        if (workspaceManager.getMirror() == null) return null;
        GitResult result = runner.run(java.util.Arrays.asList("--git-dir", workspaceManager.getMirror().toString(), "symbolic-ref", "--short", "HEAD"), null, null);
        if (!result.isSuccess()) return null;
        String value = result.getStdout().trim();
        if (value.startsWith("heads/")) return value.substring("heads/".length());
        return value.startsWith("refs/heads/") ? value.substring("refs/heads/".length()) : value;
    }

    private synchronized void push(BranchWorktree ref) {
        try {
            boolean retryAfterLocalCommit = ref.getStatus() == RefStatus.COMMITTED_PENDING_RETRY;
            log("============================================================");
            log("开始推送 " + ref.getRef().getType() + " " + ref.getRef().getName()
                    + "，第 " + (ref.getAttempts() + 1) + " 次尝试"
                    + (retryAfterLocalCommit ? "（本地有修复提交）" : ""));
            ref.setStatus(RefStatus.PUSHING);
            ref.incrementAttempts();
            update(ref);
            log("查询目标仓库当前引用");
            GitResult remoteResult = lsRemoteTarget();
            logGitResult("目标引用查询", remoteResult, false);
            if (!remoteResult.isSuccess()) {
                logGitResult("目标引用查询失败详情", remoteResult, true);
                String output = remoteResult.combinedOutput();
                ref.setStatus(classify(output));
                ref.setMessage("目标引用查询失败，已停止推送: " + lastMeaningfulLine(output));
                log("由于无法确认目标当前状态，本次不会执行推送");
                update(ref);
                return;
            }
            Map<String, String> remote = RefParser.remoteRefs(remoteResult.getStdout());
            String localId = localRefObjectId(ref);
            String remoteId = remote.get(ref.getRef().fullRef());
            if (remoteId != null) {
                if (!retryAfterLocalCommit && remoteId.equals(localId)) {
                    ref.setStatus(RefStatus.COMPLETED);
                    ref.setMessage("目标已有相同对象");
                    log("目标已存在相同引用对象 " + remoteId + "，无需再次推送");
                    update(ref);
                    return;
                }
                if (!retryAfterLocalCommit) {
                    ref.setStatus(RefStatus.CONFLICT);
                    ref.setMessage("目标已存在不同对象，未覆盖");
                    log("目标引用冲突: " + ref.getRef().fullRef() + "，目标对象=" + remoteId
                            + "，本地对象=" + localId + "；不会强制覆盖");
                    update(ref);
                    return;
                }
            }
            if (retryAfterLocalCommit && remoteId != null && !remoteId.equals(ref.getRef().getObjectId())) {
                ref.setStatus(RefStatus.CONFLICT);
                ref.setMessage("目标已有不同对象；提交后目标引用发生变化，未覆盖");
                log("目标引用已存在且与原始引用不同；即使本地修复也不会强制覆盖 " + ref.getRef().fullRef());
                update(ref);
                return;
            }
            String full = ref.getRef().fullRef();
            log("执行 git push --porcelain target " + full + ":" + full);
            GitResult result = runner.run(java.util.Arrays.asList("--git-dir", workspaceManager.getMirror().toString(),
                    "push", "--porcelain", "target", full + ":" + full), null, targetCredentials);
            logGitResult("推送结果 " + full, result, true);
            if (result.isSuccess()) {
                ref.setStatus(RefStatus.COMPLETED);
                ref.setMessage("推送成功");
            } else {
                String output = result.combinedOutput();
                RefStatus status = classify(output);
                ref.setStatus(status);
                ref.setMessage(lastMeaningfulLine(output));
                if (status == RefStatus.RULE_REJECTED) {
                    BranchWorktree real = ref;
                    try {
                        real = ensureWorktree(ref);
                    } catch (IOException worktreeError) {
                        log("无法创建规则拒绝引用的编辑工作区: " + worktreeError.getMessage());
                    }
                    RejectionReport rejection = RejectionParser.parse(ref.getRef().getName(), result,
                            real.getPath(), ref.getAttempts());
                    ref.setRejection(rejection);
                }
            }
            update(ref);
        } catch (Exception e) {
            ref.setStatus(RefStatus.NETWORK_FAILED);
            ref.setMessage(e.getMessage());
            log("推送流程异常: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            update(ref);
            error("推送 " + ref.getRef().getName() + " 失败", e);
        }
    }

    private GitResult lsRemoteTarget() {
        return runner.run(targetReferenceQueryArguments(workspaceManager.getMirror()), null, targetCredentials);
    }

    static List<String> targetReferenceQueryArguments(Path mirror) {
        return java.util.Arrays.asList("--git-dir", mirror.toAbsolutePath().toString(), "ls-remote", "target");
    }

    private String localRefObjectId(BranchWorktree ref) {
        GitResult result = runner.run(java.util.Arrays.asList("--git-dir", workspaceManager.getMirror().toString(),
                "rev-parse", ref.getRef().fullRef()), null, null);
        return result.isSuccess() ? result.getStdout().trim() : ref.getRef().getObjectId();
    }

    private void logGitResult(String title, GitResult result, boolean includeStdout) {
        log(title + "：退出码=" + result.getExitCode() + "，耗时=" + result.getDurationMillis() + " ms");
        if (includeStdout && !result.getStdout().trim().isEmpty()) {
            log("标准输出:\n" + result.getStdout().trim());
        }
        if (!result.getStderr().trim().isEmpty()) {
            log("错误输出:\n" + result.getStderr().trim());
        }
        if (result.isSuccess() && includeStdout && result.getStdout().trim().isEmpty()
                && result.getStderr().trim().isEmpty()) {
            log("Git 命令成功，未返回额外输出");
        }
    }

    private static RefStatus classify(String output) {
        String text = output == null ? "" : output.toLowerCase();
        if (text.contains("authentication failed") || text.contains("could not read username")
                || text.contains("terminal prompts disabled") || text.contains("http 401")
                || text.contains("http 403")) return RefStatus.AUTH_FAILED;
        if (RejectionParser.isRuleRejection(text) || text.contains("rejected") || text.contains("denied")) {
            return RefStatus.RULE_REJECTED;
        }
        if (text.contains("could not resolve") || text.contains("failed to connect")
                || text.contains("timed out") || text.contains("connection reset")) {
            return RefStatus.NETWORK_FAILED;
        }
        return RefStatus.NETWORK_FAILED;
    }

    private static String lastMeaningfulLine(String output) {
        if (output == null) return "";
        String[] lines = output.split("\\r?\\n");
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!lines[i].trim().isEmpty()) return lines[i].trim();
        }
        return "Git 命令失败";
    }

    private void requireSuccess(GitResult result, String prefix) throws IOException {
        if (!result.isSuccess()) throw new IOException(prefix + ": " + lastMeaningfulLine(result.combinedOutput()));
    }

    private static String key(RefInfo ref) { return ref.getType().name() + ":" + ref.getName(); }

    private void update(BranchWorktree ref) {
        report.addEvent(ref.getRef().getType() + " " + ref.getRef().getName() + " -> " + ref.getStatus().getLabel());
        if (listener != null) listener.onRefUpdated(ref);
    }

    private void log(String message) {
        report.addEvent(message);
        if (listener != null) listener.onLog(message);
    }

    private void error(String message, Throwable throwable) {
        report.addEvent(message + ": " + (throwable == null ? "" : throwable.getMessage()));
        if (listener != null) listener.onError(message, throwable);
    }

    private void closeCredentials() {
        if (sourceCredentials != null) sourceCredentials.close();
        if (targetCredentials != null) targetCredentials.close();
        sourceCredentials = null;
        targetCredentials = null;
    }

    @Override
    public void close() {
        closeCredentials();
    }
}
