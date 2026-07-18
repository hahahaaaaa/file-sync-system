package com.synccloud.filesync.controller.cloud;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.dto.CloudFileDownloadUrlDTO;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.storage.StorageProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 云端文件下载控制器
 */
@Slf4j
@RestController
@RequestMapping("/cloud/file")
@RequiredArgsConstructor
public class CloudFileDownloadController {

    private final Cloud115ApiClient apiClient;
    private final DirectoryCacheService directoryCacheService;
    private final SyncHistoryRepository historyRepository;
    private final OAuthService oAuthService;

    @PostMapping("/download")
    public void downloadSingle(@RequestBody Map<String, Object> request,
                               HttpServletRequest servletRequest,
                               HttpServletResponse response) {
        String fileId = (String) request.get("file_id");
        doDownload(fileId, servletRequest, response);
    }

    @GetMapping("/download")
    public void downloadSingleGet(@RequestParam("file_id") String fileId,
                                  HttpServletRequest servletRequest,
                                  HttpServletResponse response) {
        doDownload(fileId, servletRequest, response);
    }

    @GetMapping("/download-url")
    public ApiResponse<CloudFileDownloadUrlDTO> getDownloadUrl(@RequestParam("file_id") String fileId) {
        return buildDownloadUrlResponse(fileId);
    }

    @PostMapping("/download-url")
    public ApiResponse<CloudFileDownloadUrlDTO> postDownloadUrl(@RequestBody Map<String, Object> request) {
        Object raw = request != null ? request.get("file_id") : null;
        if (raw == null && request != null) raw = request.get("fileId");
        return buildDownloadUrlResponse(raw != null ? String.valueOf(raw) : null);
    }

    private ApiResponse<CloudFileDownloadUrlDTO> buildDownloadUrlResponse(String fileId) {
        if (fileId == null || fileId.isBlank()) {
            return ApiResponse.error("file_id 不能为空");
        }

        try {
            Map<String, Object> fileInfo = apiClient.getFileInfo(fileId);
            if (fileInfo == null) {
                return ApiResponse.error("文件不存在");
            }

            String pickCode = stringValue(fileInfo.get("pick_code"));
            if (pickCode == null || pickCode.isBlank()) {
                return ApiResponse.error("Missing pick code");
            }

            CloudFileDownloadUrlDTO dto = apiClient.getDownloadUrlInfo(pickCode);
            if (dto == null || dto.getDownloadUrl() == null || dto.getDownloadUrl().isBlank()) {
                return ApiResponse.error("获取下载地址失败");
            }

            String fileName = stringValue(fileInfo.getOrDefault("file_name", fileInfo.get("fn")));
            if (fileName == null || fileName.isBlank()) {
                fileName = dto.getFileName();
            }
            Long fileSize = numberValue(fileInfo.get("fs"));
            if (fileSize == null) fileSize = numberValue(fileInfo.get("size_byte"));
            if (fileSize == null) fileSize = dto.getFileSize();
            String sha1 = stringValue(fileInfo.get("sha1"));
            if (sha1 == null || sha1.isBlank()) sha1 = dto.getSha1();

            dto.setFileId(fileId);
            dto.setPickCode(pickCode);
            dto.setFileName(fileName != null && !fileName.isBlank() ? fileName : "download_" + fileId);
            dto.setFileSize(fileSize);
            dto.setSha1(sha1);
            dto.setMethod("GET");
            dto.setHeaders(defaultDirectDownloadHeaders());
            dto.setAcceptRanges(Boolean.TRUE);
            return ApiResponse.success("下载地址已生成", dto);
        } catch (Exception e) {
            log.error("获取115直链下载地址失败: fileId={}", fileId, e);
            return ApiResponse.error("获取下载地址失败: " + e.getMessage());
        }
    }

    private Map<String, String> defaultDirectDownloadHeaders() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36");
        headers.put("Referer", "https://115.com/");
        return headers;
    }

    private void doDownload(String fileId, HttpServletRequest request,
                            HttpServletResponse response) {
        if (fileId == null || fileId.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }

        String fileName = "download_" + fileId;
        String cloudPathStr = fileId;
        Long fileSize = null;
        long start = System.currentTimeMillis();
        long totalWritten = 0;

        log.info("收到单文件下载请求: fileId={}", fileId);

        try {
            Map<String, Object> info = apiClient.getFileInfo(fileId);
            if (info == null) {
                log.warn("文件不存在: {}", fileId);
                response.setStatus(HttpServletResponse.SC_NOT_FOUND);
                return;
            }
            fileName = (String) info.getOrDefault("file_name", info.get("fn"));
            if (fileName == null) fileName = "download_" + fileId;

            try {
                Object fs = info.get("fs");
                if (fs == null) fs = info.get("size_byte");
                if (fs instanceof Number) fileSize = ((Number) fs).longValue();
            } catch (Exception ignored) {}

            log.info("准备下载文件: {}, 大小: {}", fileName, fileSize);

            // Build full cloud path
            try {
                String parentId = (String) info.getOrDefault("parent_id", info.get("pid"));
                if (parentId != null) {
                    Map<String, Object> dir = directoryCacheService.getDirectoryInfo(parentId);
                    String dirPath = dir != null ? (String) dir.get("path") : null;
                    if (dirPath != null) {
                        cloudPathStr = (dirPath.endsWith("/") ? dirPath : dirPath + "/") + fileName;
                    } else {
                        cloudPathStr = fileName;
                    }
                } else {
                    cloudPathStr = fileName;
                }
            } catch (Exception ignored) {}

            String pickCode = (String) info.get("pick_code");

            if (fileSize != null && fileSize == 0L) {
                response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
                response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + java.net.URLEncoder.encode(fileName, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20"));
                response.setContentLength(0);
                response.flushBuffer();

                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.CLOUD115)
                        .cloudAccountId(getActiveCloudAccountId())
                        .operationType(SyncHistory.OperationType.DOWNLOAD)
                        .fileName(fileName)
                        .localPath("Browser Download")
                        .cloudPath(cloudPathStr)
                        .fileSize(0L)
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
                return;
            }

            if (pickCode == null || pickCode.isEmpty()) {
                response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Missing pick code");
                return;
            }

            // 解析 Range 请求头（断点续传）
            long rangeStart = 0;
            Long rangeEnd = null;
            boolean hasRange = false;
            String rangeHeader = request.getHeader("Range");
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                String rangeValue = rangeHeader.substring(6);
                int dashIdx = rangeValue.indexOf('-');
                if (dashIdx >= 0) {
                    String startStr = rangeValue.substring(0, dashIdx).trim();
                    String endStr = rangeValue.length() > dashIdx + 1 ? rangeValue.substring(dashIdx + 1).trim() : "";
                    if (!startStr.isEmpty()) {
                        try {
                            rangeStart = Long.parseLong(startStr);
                            hasRange = true;
                        } catch (NumberFormatException ignored) {}
                    }
                    if (!endStr.isEmpty()) {
                        try {
                            rangeEnd = Long.parseLong(endStr);
                            hasRange = true;
                        } catch (NumberFormatException ignored) {}
                    } else if (hasRange) {
                        // bytes=N- 表示从N到末尾
                        hasRange = true;
                    }
                }
            }

            // 获取对应范围的下载流
            java.io.InputStream is = apiClient.getDownloadStream(pickCode,
                    hasRange ? rangeStart : null,
                    hasRange ? rangeEnd : null);
            if (is == null) {
                response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Failed to get stream");
                return;
            }

            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + java.net.URLEncoder.encode(fileName, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20"));

            if (hasRange && fileSize != null) {
                // 206 Partial Content
                long actualEnd = rangeEnd != null ? Math.min(rangeEnd, fileSize - 1) : fileSize - 1;
                long contentLength = actualEnd - rangeStart + 1;
                response.setStatus(HttpServletResponse.SC_PARTIAL_CONTENT);
                response.setHeader("Content-Range", "bytes " + rangeStart + "-" + actualEnd + "/" + fileSize);
                response.setHeader(HttpHeaders.CONTENT_LENGTH, String.valueOf(contentLength));
                response.setHeader("Accept-Ranges", "bytes");
                log.info("断点续传下载: {}, Range: bytes={}-{}, 总大小: {}", fileName, rangeStart, actualEnd, fileSize);
            } else {
                if (fileSize != null) response.setContentLengthLong(fileSize);
                response.setHeader("Accept-Ranges", "bytes");
            }

            log.info("开始向客户端传输文件流: {}, 大小: {}", fileName, fileSize);
            try (is; java.io.OutputStream os = response.getOutputStream()) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = is.read(buffer)) != -1) {
                    os.write(buffer, 0, bytesRead);
                    totalWritten += bytesRead;
                }
                os.flush();
            }
            log.info("文件传输完成: {}, 实际写入: {}", fileName, totalWritten);

            // Record success
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.CLOUD115)
                    .cloudAccountId(getActiveCloudAccountId())
                    .operationType(SyncHistory.OperationType.DOWNLOAD)
                    .fileName(fileName)
                    .localPath("Browser Download")
                    .cloudPath(cloudPathStr)
                    .fileSize(fileSize != null ? fileSize : 0L)
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .durationMs(System.currentTimeMillis() - start)
                    .build());

        } catch (Exception e) {
            if (isClientDisconnected(e)) {
                log.warn("客户端断开连接，下载中断: {}, 已传输: {}", fileName, totalWritten);
            } else {
                log.error("Download failed", e);
                try {
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .provider(StorageProvider.CLOUD115)
                            .cloudAccountId(getActiveCloudAccountId())
                            .operationType(SyncHistory.OperationType.DOWNLOAD)
                            .fileName(fileName)
                            .localPath("Browser Download")
                            .cloudPath(cloudPathStr)
                            .fileSize(fileSize != null ? fileSize : 0L)
                            .status(SyncHistory.OperationStatus.FAILED)
                            .errorMessage(e.getMessage())
                            .durationMs(System.currentTimeMillis() - start)
                            .build());
                } catch (Exception ignored) {}

                try {
                    if (!response.isCommitted()) response.sendError(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, e.getMessage());
                } catch (Exception ignored) {}
            }
        }
    }

    /**
     * 检测异常是否由客户端断开连接导致（Broken pipe / Connection reset 等）
     */
    private boolean isClientDisconnected(Throwable e) {
        if (e == null) return false;

        // 类名匹配（覆盖 instanceof 失效场景）
        String className = e.getClass().getName();
        if (className.contains("AsyncRequestNotUsableException")
                || className.contains("ClientAbortException")
                || className.contains("EofException")
                || className.contains("CancelledKeyException")
                || className.contains("ClosedChannelException")) {
            return true;
        }

        // 消息关键字匹配
        String msg = e.getMessage();
        if (msg != null) {
            String lower = msg.toLowerCase();
            if (lower.contains("broken pipe")
                    || lower.contains("connection reset")
                    || lower.contains("connection aborted")
                    || lower.contains("an established connection was aborted")
                    || lower.contains("remote host closed connection")
                    || lower.contains("software caused connection abort")
                    || lower.contains("socket closed")
                    || lower.contains("stream closed")
                    || lower.contains("channel closed")
                    || lower.contains("connection timed out")
                    || lower.contains("read timed out")
                    || lower.contains("write timed out")) {
                return true;
            }
        }

        // 递归检查 cause 链
        Throwable cause = e.getCause();
        if (cause != null && cause != e) {
            return isClientDisconnected(cause);
        }
        return false;
    }

    private Long getActiveCloudAccountId() {
        try {
            return oAuthService.getActiveToken(StorageProvider.CLOUD115)
                    .map(t -> t.getId())
                    .orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    private String stringValue(Object value) {
        return value != null ? String.valueOf(value) : null;
    }

    private Long numberValue(Object value) {
        if (value instanceof Number number) return number.longValue();
        if (value == null) return null;
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
