package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.FileTransferProgress;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;

@Component
@ConditionalOnProperty(name = "progress.store", havingValue = "memory")
public class MemoryTransferProgressStore implements TransferProgressStore {
    private final AtomicLong ids = new AtomicLong(1);
    private final ConcurrentMap<Long, FileTransferProgress> progressById = new ConcurrentHashMap<>();

    @Override
    public FileTransferProgress save(FileTransferProgress progress) {
        if (progress.getId() == null) {
            progress.setId(ids.getAndIncrement());
            progress.setCreatedTime(LocalDateTime.now());
        }
        progress.setUpdatedTime(LocalDateTime.now());
        if (progress.getTransferredSize() == null) {
            progress.setTransferredSize(0L);
        }
        if (progress.getStatus() == null) {
            progress.setStatus(FileTransferProgress.TransferStatus.PENDING);
        }
        progressById.put(progress.getId(), progress);
        return progress;
    }

    @Override
    public Optional<FileTransferProgress> findById(Long progressId) {
        if (progressId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(progressById.get(progressId));
    }

    @Override
    public Optional<FileTransferProgress> findByFileSha1AndStatus(String fileSha1, FileTransferProgress.TransferStatus status) {
        return progressById.values().stream()
                .filter(progress -> fileSha1 != null && fileSha1.equals(progress.getFileSha1()))
                .filter(progress -> status == progress.getStatus())
                .findFirst();
    }

    @Override
    public List<FileTransferProgress> findByStatusIn(List<FileTransferProgress.TransferStatus> statuses) {
        return progressById.values().stream()
                .filter(progress -> statuses.contains(progress.getStatus()))
                .toList();
    }

    @Override
    public void deleteCompletedBefore(LocalDateTime beforeTime) {
        progressById.entrySet().removeIf(entry -> {
            FileTransferProgress progress = entry.getValue();
            return progress.getStatus() == FileTransferProgress.TransferStatus.COMPLETED
                    && progress.getCompletedTime() != null
                    && progress.getCompletedTime().isBefore(beforeTime);
        });
    }

    @Override
    public void deleteBySyncTaskId(Long taskId) {
        progressById.entrySet().removeIf(entry -> taskId != null && taskId.equals(entry.getValue().getSyncTaskId()));
    }
}
