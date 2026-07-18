package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.FileTransferProgress;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface TransferProgressStore {
    FileTransferProgress save(FileTransferProgress progress);

    Optional<FileTransferProgress> findById(Long progressId);

    Optional<FileTransferProgress> findByFileSha1AndStatus(String fileSha1, FileTransferProgress.TransferStatus status);

    List<FileTransferProgress> findByStatusIn(List<FileTransferProgress.TransferStatus> statuses);

    void deleteCompletedBefore(LocalDateTime beforeTime);

    void deleteBySyncTaskId(Long taskId);
}
