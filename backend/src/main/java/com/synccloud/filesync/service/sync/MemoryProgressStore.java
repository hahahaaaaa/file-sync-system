package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.dto.SyncProgressDTO;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
@ConditionalOnProperty(name = "progress.store", havingValue = "memory")
public class MemoryProgressStore implements ProgressStore {
    private final ConcurrentMap<Long, SyncProgressDTO> progressByTaskId = new ConcurrentHashMap<>();

    @Override
    public void saveSyncProgress(SyncProgressDTO progress) {
        if (progress == null || progress.getTaskId() == null) {
            return;
        }
        progressByTaskId.put(progress.getTaskId(), progress);
    }

    @Override
    public Optional<SyncProgressDTO> getSyncProgress(Long taskId) {
        if (taskId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(progressByTaskId.get(taskId));
    }

    @Override
    public List<SyncProgressDTO> listRunningSyncProgress() {
        return progressByTaskId.values().stream().toList();
    }

    @Override
    public void removeSyncProgress(Long taskId) {
        if (taskId != null) {
            progressByTaskId.remove(taskId);
        }
    }
}
