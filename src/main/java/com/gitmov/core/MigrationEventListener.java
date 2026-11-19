package com.gitmov.core;

import com.gitmov.model.BranchWorktree;

public interface MigrationEventListener {
    void onLog(String message);
    void onRefUpdated(BranchWorktree ref);
    void onError(String message, Throwable error);
}
