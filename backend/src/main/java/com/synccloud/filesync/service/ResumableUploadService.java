package com.synccloud.filesync.service;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.entity.FileTransferProgress;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * 可断点续传的上传服务
 * 支持大文件分块上传、网络中断恢复
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResumableUploadService {
    
    private final Cloud115ApiClient apiClient;
    private final ChunkedTransferService chunkedTransferService;
    private final TransferProgressStore transferProgressStore;
    
    /**
     * 上传文件（支持断点续传）
     * 
     * @param taskId 同步任务ID
     * @param filePath 本地文件路径
     * @param targetDirectoryId 目标云端目录ID
     * @param progressCallback 进度回调
     * @param speedLimitKBps 速度限制（KB/s）
     * @return 上传成功的文件ID或pick_code
     */
    public String uploadWithResume(
            Long taskId,
            Path filePath,
            String targetDirectoryId,
            Consumer<Long> progressCallback,
            Long speedLimitKBps) throws Exception {
        
        if (!Files.exists(filePath)) {
            throw new java.io.FileNotFoundException("文件不存在: " + filePath);
        }
        
        long fileSize = Files.size(filePath);
        String fileName = filePath.getFileName().toString();
        
        log.info("开始上传文件（支持断点续传）: {}, 大小: {}MB, 速度限制: {}KB/s",
                fileName, fileSize / 1024 / 1024, 
                speedLimitKBps != null ? speedLimitKBps : "无限制");
        
        // 1. 计算文件SHA1（流式计算，优化内存）
        String sha1 = chunkedTransferService.calculateSHA1Streaming(filePath);
        log.info("文件SHA1: {}", sha1);
        
        // 2. 检查是否有未完成的传输记录
        FileTransferProgress progress = null;
        Optional<FileTransferProgress> existingOpt = transferProgressStore
                .findByFileSha1AndStatus(sha1, FileTransferProgress.TransferStatus.PAUSED);
        
        if (existingOpt.isEmpty()) {
            existingOpt = transferProgressStore
                    .findByFileSha1AndStatus(sha1, FileTransferProgress.TransferStatus.UPLOADING);
        }
        
        boolean isResume = false;
        if (existingOpt.isPresent()) {
            FileTransferProgress existing = existingOpt.get();
            // 验证文件是否相同
            if (existing.getTotalSize().equals(fileSize) &&
                existing.getFilePath().equals(filePath.toString())) {
                progress = existing;
                isResume = true;
                log.info("发现未完成的上传，继续断点续传: 已上传 {}/{} 分块",
                        progress.getUploadedPartsSet().size(), progress.getTotalParts());
            }
        }
        
        // 3. 判断文件大小，决定上传策略
        if (fileSize <= ChunkedTransferService.SMALL_FILE_THRESHOLD) {
            // 小文件（<5MB）：直接使用原有的上传接口（已经是流式的）
            log.info("小文件直接上传: {}KB", fileSize / 1024);
            return apiClient.uploadFile(filePath, targetDirectoryId, progressCallback, speedLimitKBps);
        }
        
        // 4. 大文件：使用分块上传
        if (progress == null) {
            // 创建新的传输记录
            progress = chunkedTransferService.createOrResumeProgress(
                    taskId, filePath, sha1, fileSize, 
                    FileTransferProgress.TransferType.UPLOAD
            );
        }
        
        // 将progress声明为final，以便在lambda中使用
        final FileTransferProgress finalProgress = progress;
        
        try {
            // 5. 执行上传（支持断点续传）
            String resumePickCode = isResume ? finalProgress.getUploadId() : null;
            
            com.synccloud.filesync.dto.UploadResultDTO uploadResult = apiClient.uploadFileWithDetails(
                    filePath, targetDirectoryId, (bytes) -> {
                        // 更新传输进度
                        updateProgressBytes(finalProgress.getId(), bytes);
                        
                        // 调用外部进度回调
                        if (progressCallback != null) {
                            progressCallback.accept(bytes);
                        }
                    }, speedLimitKBps, resumePickCode
            );
            
            // 6. 保存pick_code和OSS信息
            if (uploadResult.getPickCode() != null) {
                saveOssParameters(finalProgress.getId(), 
                    uploadResult.getBucket(), 
                    uploadResult.getObject(), 
                    uploadResult.getPickCode());
            }
            
            // 7. 标记为完成
            markAsCompleted(finalProgress.getId());
            
            return uploadResult.getFileId() != null ? uploadResult.getFileId() : uploadResult.getPickCode();
            
        } catch (Exception e) {
            log.error("上传失败: {}", fileName, e);
            // 标记为暂停，而不是失败，以便后续可以恢复
            chunkedTransferService.pauseTransfer(finalProgress.getId());
            throw e;
        }
    }
    
    /**
     * 保存OSS参数到传输进度
     */
    @Transactional
    public void saveOssParameters(Long progressId, String bucket, String object, String pickCode) {
        transferProgressStore.findById(progressId).ifPresent(progress -> {
            progress.setBucket(bucket);
            progress.setObjectKey(object);
            if (pickCode != null) {
                progress.setUploadId(pickCode); // 使用uploadId字段存储pick_code
            }
            transferProgressStore.save(progress);
            log.info("已保存OSS参数: pick_code={}, bucket={}, object={}", pickCode, bucket, object);
        });
    }
    
    /**
     * 更新传输字节数
     */
    @Transactional
    public void updateProgressBytes(Long progressId, long bytes) {
        transferProgressStore.findById(progressId).ifPresent(progress -> {
            progress.setTransferredSize(bytes);
            progress.setStatus(FileTransferProgress.TransferStatus.UPLOADING);
            transferProgressStore.save(progress);
        });
    }
    
    /**
     * 标记传输完成
     */
    @Transactional
    public void markAsCompleted(Long progressId) {
        transferProgressStore.findById(progressId).ifPresent(progress -> {
            progress.setStatus(FileTransferProgress.TransferStatus.COMPLETED);
            progress.setCompletedTime(java.time.LocalDateTime.now());
            transferProgressStore.save(progress);
            log.info("文件上传完成: {}", progress.getFileName());
        });
    }
    
    /**
     * 取消上传
     */
    @Transactional
    public void cancelUpload(Long progressId) {
        chunkedTransferService.cancelTransfer(progressId);
    }
    
    /**
     * 暂停上传
     */
    @Transactional
    public void pauseUpload(Long progressId) {
        chunkedTransferService.pauseTransfer(progressId);
    }
    
    /**
     * 获取可恢复的上传列表
     */
    public java.util.List<FileTransferProgress> getResumableUploads() {
        return chunkedTransferService.getResumableTransfers()
                .stream()
                .filter(p -> p.getTransferType() == FileTransferProgress.TransferType.UPLOAD)
                .collect(java.util.stream.Collectors.toList());
    }
    
    /**
     * 清理历史传输记录
     */
    @Transactional
    public void cleanupHistory(int keepDays) {
        chunkedTransferService.cleanupCompletedRecords(keepDays);
    }
}
