package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.dto.SyncProgressDTO;

import java.util.List;
import java.util.Optional;

public interface ProgressStore {
    void saveSyncProgress(SyncProgressDTO progress);

    Optional<SyncProgressDTO> getSyncProgress(Long taskId);

    List<SyncProgressDTO> listRunningSyncProgress();

    void removeSyncProgress(Long taskId);
}
