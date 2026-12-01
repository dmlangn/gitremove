package com.gitmov.core;

import com.gitmov.model.AuthConfig;
import com.gitmov.model.BranchWorktree;
import com.gitmov.model.MigrationConfig;
import com.gitmov.model.RefInfo;
import com.gitmov.model.RefStatus;
import com.gitmov.model.RejectionReport;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.Assert.*;

public class WorkspaceStateStoreTest {
    @Test public void restoresPendingCommittedAndStatusStateWithoutCredentials() throws Exception {
        Path root = Files.createTempDirectory("gitmov-state-");
        try {
            Path run = root.resolve("run-1");
            Path worktree = run.resolve("worktrees/branch-main");
            Files.createDirectories(worktree);
            Path pending = worktree.resolve("pending.txt");
            Files.write(pending, "pending\n".getBytes(StandardCharsets.UTF_8));
            AuthConfig sourceAuth = new AuthConfig(AuthConfig.Mode.TOKEN, "source-user", "source-secret");
            AuthConfig targetAuth = new AuthConfig(AuthConfig.Mode.TOKEN, "target-user", "target-secret");
            MigrationConfig config = new MigrationConfig("https://old.example/group/repo.git",
                    "https://new.example/group/repo.git", sourceAuth, targetAuth,
                    "Migration", "migration@example.invalid", root);
            RefInfo info = new RefInfo("main", "1111111111111111111111111111111111111111", RefInfo.Type.BRANCH);
            BranchWorktree branch = new BranchWorktree(info, worktree);
            branch.restoreOriginalCommit(info.getObjectId());
            branch.restoreAttempts(3);
            branch.setStatus(RefStatus.MODIFIED_PENDING_COMMIT);
            branch.setMessage("等待提交");
            branch.recordToolWorkingFile("pending.txt", pending);
            branch.recordToolWorkingDeletion("deleted/past.txt");
            branch.recordToolFileChange("committed.txt", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "100644",
                    "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb", "100644");
            branch.setRejection(new RejectionReport("main", 1, "remote rejected", Arrays.asList("pending.txt"), 3));

            WorkspaceStateStore store = new WorkspaceStateStore();
            store.save(run, config, Arrays.asList(branch), Arrays.asList("event one"));
            String persisted = new String(Files.readAllBytes(run.resolve(WorkspaceStateStore.FILE_NAME)), StandardCharsets.UTF_8);
            assertFalse(persisted.contains("source-secret"));
            assertFalse(persisted.contains("target-secret"));
            assertFalse(persisted.contains("source-user"));
            assertFalse(persisted.contains("target-user"));

            WorkspaceStateStore.LoadedState loaded = store.load(run);
            assertEquals("https://new.example/group/repo.git", loaded.getConfig().getTargetUrl());
            assertEquals(1, loaded.getRefs().size());
            BranchWorktree restored = loaded.getRefs().get(0);
            assertEquals(worktree.toAbsolutePath().normalize(), restored.getPath());
            assertEquals(3, restored.getAttempts());
            assertEquals(RefStatus.MODIFIED_PENDING_COMMIT, restored.getStatus());
            assertEquals(2, restored.getToolWorkingSnapshots().size());
            assertEquals(BranchWorktree.ChangeOperation.DELETE,
                    restored.getToolWorkingSnapshots().get("deleted/past.txt").getOperation());
            assertEquals("bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                    restored.getToolFileChanges().get("committed.txt").getModifiedObjectId());
            assertEquals("remote rejected", restored.getRejection().getRawMessage());
            assertEquals(Arrays.asList("event one"), loaded.getEvents());
        } finally { delete(root); }
    }

    private static void delete(Path path) throws Exception {
        if (Files.isDirectory(path)) try (java.nio.file.DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
            for (Path child : stream) delete(child);
        }
        path.toFile().setWritable(true); Files.deleteIfExists(path);
    }
}
