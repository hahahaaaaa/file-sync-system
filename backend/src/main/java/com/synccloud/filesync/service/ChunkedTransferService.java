package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.FileTransferProgress;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 分块传输服务
 * 支持断点续传和流式传输，优化内存占用
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChunkedTransferService {
    
    private final TransferProgressStore transferProgressStore;
    
    /**
     * 默认分块大小：5MB（符合大多数OSS的最小分块要求）
     */
    public static final long DEFAULT_CHUNK_SIZE = 5 * 1024 * 1024;
    
    /**
     * 最小分块大小：100KB
     */
    public static final long MIN_CHUNK_SIZE = 100 * 1024;
    
    /**
     * 最大分块大小：100MB
     */
    public static final long MAX_CHUNK_SIZE = 100 * 1024 * 1024;
    
    /**
     * 小文件阈值：5MB以下的文件不使用分块传输
     */
    public static final long SMALL_FILE_THRESHOLD = 5 * 1024 * 1024;
    
    /**
     * 流式计算文件SHA1（内存优化）
     * 使用固定大小的buffer，避免一次性读取整个文件
     */
    public String calculateSHA1Streaming(Path filePath) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        
        try (InputStream fis = Files.newInputStream(filePath);
             BufferedInputStream bis = new BufferedInputStream(fis, 8192)) {
            
            byte[] buffer = new byte[8192];
            int bytesRead;
            
            while ((bytesRead = bis.read(buffer)) != -1) {
                digest.update(buffer, 0, bytesRead);
            }
        }
        
        byte[] hashBytes = digest.digest();
        StringBuilder sb = new StringBuilder();
        for (byte b : hashBytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString().toUpperCase();
    }
    
    /**
     * 创建或恢复传输进度
     */
    @Transactional
    public FileTransferProgress createOrResumeProgress(
            Long taskId,
            Path filePath,
            String sha1,
            long fileSize,
            FileTransferProgress.TransferType transferType) {
        
        // 查找是否存在未完成的传输记录
        Optional<FileTransferProgress> existingOpt = transferProgressStore
            .findByFileSha1AndStatus(sha1, FileTransferProgress.TransferStatus.PAUSED);
        
        if (existingOpt.isEmpty()) {
            existingOpt = transferProgressStore
                .findByFileSha1AndStatus(sha1, FileTransferProgress.TransferStatus.UPLOADING);
        }
        
        if (existingOpt.isPresent()) {
            FileTransferProgress existing = existingOpt.get();
            // 检查文件是否相同
            if (existing.getTotalSize().equals(fileSize) && 
                existing.getFilePath().equals(filePath.toString())) {
                log.info("恢复断点续传: {}, 已传输: {}/{}", 
                    filePath.getFileName(), existing.getTransferredSize(), fileSize);
                return existing;
            }
        }
        
        // 创建新的传输记录
        long chunkSize = calculateOptimalChunkSize(fileSize);
        int totalParts = (int) Math.ceil((double) fileSize / chunkSize);
        
        FileTransferProgress progress = FileTransferProgress.builder()
            .syncTaskId(taskId)
            .filePath(filePath.toString())
            .fileName(filePath.getFileName().toString())
            .fileSha1(sha1)
            .totalSize(fileSize)
            .transferredSize(0L)
            .chunkSize(chunkSize)
            .totalParts(totalParts)
            .uploadedParts("")
            .status(FileTransferProgress.TransferStatus.PENDING)
            .transferType(transferType)
            .build();
        
        return transferProgressStore.save(progress);
    }
    
    /**
     * 计算最优分块大小
     * 根据文件大小动态调整分块大小，平衡性能和可靠性
     */
    public long calculateOptimalChunkSize(long fileSize) {
        // 小文件不分块
        if (fileSize <= SMALL_FILE_THRESHOLD) {
            return fileSize;
        }
        
        // 100MB以下：5MB分块
        if (fileSize <= 100 * 1024 * 1024) {
            return 5 * 1024 * 1024;
        }
        
        // 1GB以下：10MB分块
        if (fileSize <= 1024 * 1024 * 1024) {
            return 10 * 1024 * 1024;
        }
        
        // 10GB以下：20MB分块
        if (fileSize <= 10L * 1024 * 1024 * 1024) {
            return 20 * 1024 * 1024;
        }
        
        // 更大的文件：50MB分块
        return 50 * 1024 * 1024;
    }
    
    /**
     * 读取文件分块（流式读取，内存优化）
     * @param filePath 文件路径
     * @param partNumber 分块编号（从1开始）
     * @param chunkSize 分块大小
     * @return 分块数据的InputStream
     */
    public InputStream readChunk(Path filePath, int partNumber, long chunkSize) throws IOException {
        long offset = (long) (partNumber - 1) * chunkSize;
        long fileSize = Files.size(filePath);
        long length = Math.min(chunkSize, fileSize - offset);
        
        if (offset >= fileSize) {
            throw new IOException("Chunk offset exceeds file size");
        }
        
        return new ChunkedInputStream(filePath, offset, length);
    }
    
    /**
     * 更新传输进度
     */
    @Transactional
    public void updateProgress(Long progressId, int partNumber, long bytesTransferred) {
        transferProgressStore.findById(progressId).ifPresent(progress -> {
            progress.addUploadedPart(partNumber);
            progress.setTransferredSize(progress.getTransferredSize() + bytesTransferred);
            
            if (progress.isAllPartsUploaded()) {
                progress.setStatus(FileTransferProgress.TransferStatus.COMPLETED);
                progress.setCompletedTime(LocalDateTime.now());
            } else {
                progress.setStatus(FileTransferProgress.TransferStatus.UPLOADING);
            }
            
            transferProgressStore.save(progress);
        });
    }
    
    /**
     * 标记传输失败
     */
    @Transactional
    public void markFailed(Long progressId, String errorMessage) {
        transferProgressStore.findById(progressId).ifPresent(progress -> {
            progress.setStatus(FileTransferProgress.TransferStatus.FAILED);
            progress.setErrorMessage(errorMessage);
            transferProgressStore.save(progress);
        });
    }
    
    /**
     * 暂停传输
     */
    @Transactional
    public void pauseTransfer(Long progressId) {
        transferProgressStore.findById(progressId).ifPresent(progress -> {
            if (progress.getStatus() == FileTransferProgress.TransferStatus.UPLOADING ||
                progress.getStatus() == FileTransferProgress.TransferStatus.DOWNLOADING) {
                progress.setStatus(FileTransferProgress.TransferStatus.PAUSED);
                transferProgressStore.save(progress);
                log.info("传输已暂停: {}", progress.getFileName());
            }
        });
    }
    
    /**
     * 取消传输
     */
    @Transactional
    public void cancelTransfer(Long progressId) {
        transferProgressStore.findById(progressId).ifPresent(progress -> {
            progress.setStatus(FileTransferProgress.TransferStatus.CANCELLED);
            transferProgressStore.save(progress);
            log.info("传输已取消: {}", progress.getFileName());
        });
    }
    
    /**
     * 清理已完成的传输记录（保留最近N天）
     */
    @Transactional
    public void cleanupCompletedRecords(int keepDays) {
        LocalDateTime beforeTime = LocalDateTime.now().minusDays(keepDays);
        transferProgressStore.deleteCompletedBefore(beforeTime);
        log.info("已清理{}天前的传输记录", keepDays);
    }
    
    /**
     * 获取可恢复的传输列表
     */
    public List<FileTransferProgress> getResumableTransfers() {
        return transferProgressStore.findByStatusIn(Arrays.asList(
            FileTransferProgress.TransferStatus.PAUSED,
            FileTransferProgress.TransferStatus.FAILED
        ));
    }
    
    /**
     * 分块输入流（内存优化）
     * 只读取文件的指定部分，不会一次性加载整个文件到内存
     */
    private static class ChunkedInputStream extends InputStream {
        private final RandomAccessFile file;
        private final long startOffset;
        private final long length;
        private long position;
        
        public ChunkedInputStream(Path filePath, long offset, long length) throws IOException {
            this.file = new RandomAccessFile(filePath.toFile(), "r");
            this.startOffset = offset;
            this.length = length;
            this.position = 0;
            this.file.seek(offset);
        }
        
        @Override
        public int read() throws IOException {
            if (position >= length) {
                return -1;
            }
            int b = file.read();
            if (b != -1) {
                position++;
            }
            return b;
        }
        
        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (position >= length) {
                return -1;
            }
            
            long remaining = length - position;
            int toRead = (int) Math.min(len, remaining);
            
            int bytesRead = file.read(b, off, toRead);
            if (bytesRead > 0) {
                position += bytesRead;
            }
            return bytesRead;
        }
        
        @Override
        public long skip(long n) throws IOException {
            long toSkip = Math.min(n, length - position);
            long skipped = file.skipBytes((int) toSkip);
            position += skipped;
            return skipped;
        }
        
        @Override
        public int available() throws IOException {
            return (int) Math.min(length - position, Integer.MAX_VALUE);
        }
        
        @Override
        public void close() throws IOException {
            file.close();
        }
        
        @Override
        public synchronized void mark(int readlimit) {
            // Not supported
        }
        
        @Override
        public synchronized void reset() throws IOException {
            throw new IOException("mark/reset not supported");
        }
        
        @Override
        public boolean markSupported() {
            return false;
        }
    }
    
    /**
     * 流式传输包装器（支持进度回调和速度限制）
     */
    public static class StreamingTransferWrapper {
        private final InputStream inputStream;
        private final Consumer<Long> progressCallback;
        private final Long speedLimitBytesPerSec;
        private final AtomicLong totalBytesTransferred;
        private long lastProgressTime;
        private long transferStartTime;
        
        public StreamingTransferWrapper(
                InputStream inputStream,
                Consumer<Long> progressCallback,
                Long speedLimitBytesPerSec) {
            this.inputStream = inputStream;
            this.progressCallback = progressCallback;
            this.speedLimitBytesPerSec = speedLimitBytesPerSec;
            this.totalBytesTransferred = new AtomicLong(0);
            this.lastProgressTime = System.currentTimeMillis();
            this.transferStartTime = System.currentTimeMillis();
        }
        
        public InputStream wrapStream() {
            return new InputStream() {
                @Override
                public int read() throws IOException {
                    applySpeedLimit(1);
                    int b = inputStream.read();
                    if (b != -1) {
                        updateProgress(1);
                    }
                    return b;
                }
                
                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    applySpeedLimit(len);
                    int bytesRead = inputStream.read(b, off, len);
                    if (bytesRead > 0) {
                        updateProgress(bytesRead);
                    }
                    return bytesRead;
                }
                
                @Override
                public void close() throws IOException {
                    inputStream.close();
                }
            };
        }
        
        private void applySpeedLimit(int bytes) {
            if (speedLimitBytesPerSec == null || speedLimitBytesPerSec <= 0) {
                return;
            }
            
            long elapsed = System.currentTimeMillis() - transferStartTime;
            long expectedTime = (totalBytesTransferred.get() * 1000) / speedLimitBytesPerSec;
            long sleepTime = expectedTime - elapsed;
            
            if (sleepTime > 0) {
                try {
                    Thread.sleep(sleepTime);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        
        private void updateProgress(long bytes) {
            long transferred = totalBytesTransferred.addAndGet(bytes);
            
            if (progressCallback != null) {
                long now = System.currentTimeMillis();
                // 每100ms更新一次进度，避免回调过于频繁
                if (now - lastProgressTime >= 100) {
                    progressCallback.accept(transferred);
                    lastProgressTime = now;
                }
            }
        }
    }
}
