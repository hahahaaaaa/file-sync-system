package com.synccloud.filesync.client.cloud115;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.dto.CloudFileDownloadUrlDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 115网盘文件下载客户端
 * 负责文件下载、视频播放URL获取
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Cloud115DownloadClient {

    private final Cloud115BaseClient baseClient;
    private final Cloud115DirectoryClient directoryClient;

    /**
     * 获取文件下载地址
     */
    public String getDownloadUrl(String pickCode) throws Exception {
        CloudFileDownloadUrlDTO info = getDownloadUrlInfo(pickCode);
        return info != null ? info.getDownloadUrl() : null;
    }

    /**
     * 获取文件下载地址和115返回的文件元数据。
     */
    public CloudFileDownloadUrlDTO getDownloadUrlInfo(String pickCode) throws Exception {
        return getDownloadUrlInfo(pickCode, null);
    }

    private CloudFileDownloadUrlDTO getDownloadUrlInfo(String pickCode, String targetAccountId) throws Exception {

        Map<String, String> data = new HashMap<>();
        data.put("pick_code", pickCode);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/ufile/downurl", null, data, false, targetAccountId);

        CloudFileDownloadUrlDTO info = extractDownurlInfo(response);
        if (info == null || info.getDownloadUrl() == null || info.getDownloadUrl().isBlank()) {
            log.warn("115 未返回文件下载地址");
            return null;
        }
        if (info.getPickCode() == null || info.getPickCode().isBlank()) {
            info.setPickCode(pickCode);
        }
        return info;
    }

    /**
     * 获取文件下载流
     */
    public InputStream getDownloadStream(String pickCode) throws Exception {
        return getDownloadStream(pickCode, null, null);
    }

    public InputStream getDownloadStream(String pickCode, String targetAccountId) throws Exception {
        var info = getDownloadUrlInfo(pickCode, targetAccountId);
        if (info == null) throw new java.io.IOException("115 未返回文件下载地址");
        return baseClient.sendDownloadRequest(info.getDownloadUrl(), null);
    }

    /**
     * 获取文件下载流（支持 Range 断点续传）
     */
    public InputStream getDownloadStream(String pickCode, Long startByte, Long endByte) throws Exception {
        String downloadUrl = getDownloadUrl(pickCode);
        if (downloadUrl == null) return null;

        log.info("开始获取下载流, URL: {}, Range: {}-{}",
                downloadUrl.substring(0, Math.min(80, downloadUrl.length())),
                startByte != null ? startByte : "0",
                endByte != null ? endByte : "end");

        Map<String, String> extraHeaders = null;
        if (startByte != null || endByte != null) {
            long start = startByte != null ? startByte : 0;
            extraHeaders = Map.of("Range", "bytes=" + start + "-" + (endByte != null ? String.valueOf(endByte) : ""));
        }

        return baseClient.sendDownloadRequest(downloadUrl, extraHeaders);
    }

    /**
     * 下载文件
     */
    public boolean downloadFile(String pickCode, Path targetPath, Consumer<Long> progressCallback) throws Exception {
        log.info("开始下载文件, pickCode: {} -> {}", pickCode, targetPath);

        Map<String, String> data = new HashMap<>();
        data.put("pick_code", pickCode);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/ufile/downurl", null, data);

        String downloadUrl = extractDownurlUrl(response);
        if (downloadUrl == null || downloadUrl.isBlank()) {
            log.error("无法获取下载URL, pickCode={}, 响应: {}", pickCode, response);
            return false;
        }

        return downloadFileByUrl(downloadUrl, targetPath, progressCallback);
    }

    /**
     * 通过URL直接下载文件
     */
    public boolean downloadFileByUrl(String downloadUrl, Path targetPath, Consumer<Long> progressCallback) {
        Path tempPath = Paths.get(targetPath.toString() + ".downloading");
        try {
            log.info("获取到下载URL: {}", downloadUrl.substring(0, Math.min(100, downloadUrl.length())) + "...");

            // 确保目标目录存在
            Files.createDirectories(targetPath.getParent());

            // 如果已存在完整的正式文件，直接返回成功
            if (Files.exists(targetPath) && Files.size(targetPath) > 0) {
                long existingSize = Files.size(targetPath);
                log.info("目标文件已存在，跳过下载: {} ({} bytes)", targetPath.getFileName(), existingSize);
                if (progressCallback != null) {
                    progressCallback.accept(existingSize);
                }
                // 清理可能遗留的临时文件
                try { Files.deleteIfExists(tempPath); } catch (Exception ignored) {}
                return true;
            }

            // 检查是否有遗留的临时文件，如果有且大小匹配预期，尝试断点续传
            long resumeFrom = 0;
            if (Files.exists(tempPath)) {
                resumeFrom = Files.size(tempPath);
                if (resumeFrom > 0) {
                    log.info("发现未完成的临时文件，尝试续传: {} (已下载 {} bytes)", tempPath.getFileName(), resumeFrom);
                }
            }

            Map<String, String> extraHeaders = resumeFrom > 0
                    ? Map.of("Range", "bytes=" + resumeFrom + "-")
                    : null;
            InputStream in = baseClient.sendDownloadRequest(downloadUrl, extraHeaders);
            if (in == null) {
                log.error("下载失败，无法获取下载流");
                return false;
            }

            try (in;
                 OutputStream out = Files.newOutputStream(tempPath,
                         java.nio.file.StandardOpenOption.CREATE,
                         java.nio.file.StandardOpenOption.APPEND)) {

                byte[] buffer = new byte[256 * 1024];
                long downloadedInThisSession = 0;
                int bytesRead;
                long lastCallbackTime = System.currentTimeMillis();
                long lastCallbackBytes = 0;
                final long CALLBACK_INTERVAL_MS = 100;
                final long CALLBACK_INTERVAL_BYTES = 10L * 1024 * 1024;

                while ((bytesRead = in.read(buffer)) != -1) {
                    if (Thread.interrupted()) {
                        throw new InterruptedException("下载被中断");
                    }
                    out.write(buffer, 0, bytesRead);
                    downloadedInThisSession += bytesRead;
                    if (progressCallback != null) {
                        long now = System.currentTimeMillis();
                        long totalDownloaded = resumeFrom + downloadedInThisSession;
                        if (now - lastCallbackTime >= CALLBACK_INTERVAL_MS
                                || totalDownloaded - lastCallbackBytes >= CALLBACK_INTERVAL_BYTES) {
                            progressCallback.accept(totalDownloaded);
                            lastCallbackTime = now;
                            lastCallbackBytes = totalDownloaded;
                        }
                    }
                }
                // 确保最终进度被回调
                if (progressCallback != null) {
                    progressCallback.accept(resumeFrom + downloadedInThisSession);
                }
            }

            // 下载完成，重命名临时文件为正式文件
            Files.move(tempPath, targetPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            log.info("文件下载完成: {} ({} bytes)", targetPath, Files.size(targetPath));
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.info("文件下载已中断: {}", targetPath);
            return false;
        } catch (Exception e) {
            if (isExpectedDownloadInterruption(e)) {
                log.info("文件下载已停止: {}", targetPath);
                return false;
            }
            log.error("文件下载异常: {}", targetPath, e);
            return false;
        }
    }

    private boolean isExpectedDownloadInterruption(Throwable e) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                return true;
            }
            String message = current.getMessage();
            if (message != null && (message.contains("任务已停止") || message.contains("下载被中断"))) {
                return true;
            }
            current = current.getCause();
        }
        return Thread.currentThread().isInterrupted();
    }

    /**
     * 下载文件夹（使用文件夹的pick_code直接下载）
     */
    public boolean downloadFolder(String directoryId, Path targetPath, Consumer<Long> progressCallback) throws Exception {
        log.info("开始下载文件夹, directoryId: {} -> {}", directoryId, targetPath);

        // 获取文件夹的pick_code
        String pickCode = directoryClient.getDirectoryPickCode(directoryId);
        if (pickCode == null || pickCode.isEmpty()) {
            log.error("无法获取文件夹的pick_code, directoryId: {}", directoryId);
            return false;
        }

        log.info("获取到文件夹pick_code: {}", pickCode);

        // 使用文件夹的pick_code获取下载地址
        Map<String, String> data = new HashMap<>();
        data.put("pick_code", pickCode);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/ufile/downurl", null, data);

        if (response == null || !response.has("data")) {
            log.error("获取文件夹下载链接失败: {}", response);
            return false;
        }

        JsonNode dataNode = response.get("data");
        String downloadUrl = null;
        String fileName = null;
        long fileSize = 0;

        Iterator<String> fieldNames = dataNode.fieldNames();
        while (fieldNames.hasNext()) {
            String fieldName = fieldNames.next();
            JsonNode fileNode = dataNode.get(fieldName);
            if (fileNode.has("url") && fileNode.get("url").has("url")) {
                downloadUrl = fileNode.get("url").get("url").asText();
                fileName = fileNode.has("file_name") ? fileNode.get("file_name").asText() : "folder.zip";
                fileSize = fileNode.has("file_size") ? fileNode.get("file_size").asLong() : 0;
                break;
            }
        }

        if (downloadUrl == null || downloadUrl.isEmpty()) {
            log.error("无法获取文件夹下载URL, 响应: {}", dataNode);
            return false;
        }

        log.info("获取到文件夹下载URL: {}, 文件名: {}, 大小: {}",
                downloadUrl.substring(0, Math.min(100, downloadUrl.length())) + "...", fileName, fileSize);

        // 确保目标目录存在
        Files.createDirectories(targetPath);

        // 下载文件（可能是zip包）
        Path downloadPath = targetPath.resolve(fileName);

        InputStream downloadIn = baseClient.sendDownloadRequest(downloadUrl, null);
        if (downloadIn == null) {
            log.error("文件夹下载失败，无法获取下载流");
            return false;
        }

        try (InputStream in = downloadIn;
             OutputStream out = Files.newOutputStream(downloadPath)) {

            byte[] buffer = new byte[8192];
            long downloaded = 0;
            int bytesRead;

            long lastCallbackTime = System.currentTimeMillis();
            long lastCallbackBytes = 0;
            final long CALLBACK_INTERVAL_MS = 100;
            final long CALLBACK_INTERVAL_BYTES = 512 * 1024;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
                downloaded += bytesRead;
                if (progressCallback != null) {
                    long now = System.currentTimeMillis();
                    if (now - lastCallbackTime >= CALLBACK_INTERVAL_MS
                            || downloaded - lastCallbackBytes >= CALLBACK_INTERVAL_BYTES) {
                        progressCallback.accept(downloaded);
                        lastCallbackTime = now;
                        lastCallbackBytes = downloaded;
                    }
                }
            }
            // 确保最终进度被回调
            if (progressCallback != null) {
                progressCallback.accept(downloaded);
            }
        }

        log.info("文件夹下载完成: {}", downloadPath);
        return true;
    }

    /**
     * 下载文件夹并解压到指定目录
     */
    public boolean downloadFolderAndExtract(String directoryId, Path targetPath, Consumer<Long> progressCallback) throws Exception {
        log.info("开始下载并解压文件夹, directoryId: {} -> {}", directoryId, targetPath);

        // 获取文件夹的pick_code
        String pickCode = directoryClient.getDirectoryPickCode(directoryId);
        if (pickCode == null || pickCode.isEmpty()) {
            log.error("无法获取文件夹的pick_code, directoryId: {}", directoryId);
            return false;
        }

        log.info("获取到文件夹pick_code: {}", pickCode);

        // 使用文件夹的pick_code获取下载地址
        Map<String, String> data = new HashMap<>();
        data.put("pick_code", pickCode);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/ufile/downurl", null, data);

        if (response == null || !response.has("data")) {
            log.error("获取文件夹下载链接失败: {}", response);
            return false;
        }

        JsonNode dataNode = response.get("data");
        String downloadUrl = null;
        String fileName = null;

        Iterator<String> fieldNames = dataNode.fieldNames();
        while (fieldNames.hasNext()) {
            String fieldName = fieldNames.next();
            JsonNode fileNode = dataNode.get(fieldName);
            if (fileNode.has("url") && fileNode.get("url").has("url")) {
                downloadUrl = fileNode.get("url").get("url").asText();
                fileName = fileNode.has("file_name") ? fileNode.get("file_name").asText() : "folder.zip";
                break;
            }
        }

        if (downloadUrl == null || downloadUrl.isEmpty()) {
            log.error("无法获取文件夹下载URL");
            return false;
        }

        // 确保目标目录存在
        Files.createDirectories(targetPath);

        // 下载到临时文件
        Path tempFile = targetPath.resolve(fileName);

        InputStream downloadIn = baseClient.sendDownloadRequest(downloadUrl, null);
        if (downloadIn == null) {
            log.error("文件夹下载失败，无法获取下载流");
            return false;
        }

        // 下载文件
        try (InputStream in = downloadIn;
             OutputStream out = Files.newOutputStream(tempFile)) {

            byte[] buffer = new byte[8192];
            long downloaded = 0;
            int bytesRead;

            long lastCallbackTime = System.currentTimeMillis();
            long lastCallbackBytes = 0;
            final long CALLBACK_INTERVAL_MS = 100;
            final long CALLBACK_INTERVAL_BYTES = 512 * 1024;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
                downloaded += bytesRead;
                if (progressCallback != null) {
                    long now = System.currentTimeMillis();
                    if (now - lastCallbackTime >= CALLBACK_INTERVAL_MS
                            || downloaded - lastCallbackBytes >= CALLBACK_INTERVAL_BYTES) {
                        progressCallback.accept(downloaded);
                        lastCallbackTime = now;
                        lastCallbackBytes = downloaded;
                    }
                }
            }
            // 确保最终进度被回调
            if (progressCallback != null) {
                progressCallback.accept(downloaded);
            }
        }

        log.info("文件夹下载完成: {}", tempFile);

        // 如果是zip文件，解压到目标目录
        if (fileName.toLowerCase().endsWith(".zip")) {
            log.info("开始解压zip文件...");
            try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(Files.newInputStream(tempFile))) {
                java.util.zip.ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    Path entryPath = targetPath.resolve(entry.getName());
                    if (entry.isDirectory()) {
                        Files.createDirectories(entryPath);
                    } else {
                        Files.createDirectories(entryPath.getParent());
                        try (OutputStream out = Files.newOutputStream(entryPath)) {
                            byte[] buffer = new byte[8192];
                            int len;
                            while ((len = zis.read(buffer)) > 0) {
                                out.write(buffer, 0, len);
                            }
                        }
                    }
                    zis.closeEntry();
                }
            }
            // 解压完成后删除临时zip文件
            Files.deleteIfExists(tempFile);
            log.info("解压完成，已删除临时文件");
        }

        return true;
    }

    /**
     * 获取视频播放信息
     */
    public JsonNode getVideoPlay(String pickCode) throws Exception {
        return getVideoPlay(pickCode, null);
    }

    public JsonNode getVideoPlay(String pickCode, String targetAccountId) throws Exception {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pick_code", pickCode);
        return baseClient.makeApiRequest("GET", "/open/video/play", params, null, false, targetAccountId);
    }

    public JsonNode getVideoHistory(String pickCode) throws Exception {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pick_code", pickCode);
        return baseClient.makeApiRequest("GET", "/open/video/history", params, null);
    }

    public JsonNode saveVideoHistory(String pickCode, Long time, Boolean watchEnd) throws Exception {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("pick_code", pickCode);
        if (time != null) {
            data.put("time", String.valueOf(time));
        }
        if (watchEnd != null) {
            data.put("watch_end", watchEnd ? "1" : "0");
        }
        return baseClient.makeApiRequest("POST", "/open/video/history", null, data);
    }

    String extractDownurlUrl(JsonNode response) {
        CloudFileDownloadUrlDTO info = extractDownurlInfo(response);
        return info != null ? info.getDownloadUrl() : null;
    }

    CloudFileDownloadUrlDTO extractDownurlInfo(JsonNode response) {
        if (response == null) return null;
        if (!response.has("data")) return null;

        JsonNode dataNode = response.get("data");
        if (dataNode == null || dataNode.isNull()) return null;

        if (dataNode.isObject()) {
            CloudFileDownloadUrlDTO direct = readInfoFromFileNode(dataNode);
            if (direct != null && direct.getDownloadUrl() != null && !direct.getDownloadUrl().isBlank()) return direct;

            Iterator<String> fieldNames = dataNode.fieldNames();
            while (fieldNames.hasNext()) {
                String fieldName = fieldNames.next();
                JsonNode fileNode = dataNode.get(fieldName);
                CloudFileDownloadUrlDTO info = readInfoFromFileNode(fileNode);
                if (info != null && info.getDownloadUrl() != null && !info.getDownloadUrl().isBlank()) return info;
            }
            return null;
        }

        if (dataNode.isArray()) {
            for (JsonNode item : dataNode) {
                CloudFileDownloadUrlDTO info = readInfoFromFileNode(item);
                if (info != null && info.getDownloadUrl() != null && !info.getDownloadUrl().isBlank()) return info;
            }
        }

        return null;
    }

    private CloudFileDownloadUrlDTO readInfoFromFileNode(JsonNode fileNode) {
        String url = readUrlFromFileNode(fileNode);
        if (url == null || url.isBlank()) return null;

        return CloudFileDownloadUrlDTO.builder()
                .fileName(readText(fileNode, "file_name"))
                .fileSize(readLong(fileNode, "file_size"))
                .pickCode(readText(fileNode, "pick_code"))
                .sha1(readText(fileNode, "sha1"))
                .downloadUrl(url)
                .method("GET")
                .acceptRanges(true)
                .build();
    }

    private String readUrlFromFileNode(JsonNode fileNode) {
        if (fileNode == null || fileNode.isNull()) return null;
        JsonNode urlNode = fileNode.get("url");
        if (urlNode == null || urlNode.isNull()) return null;

        if (urlNode.isTextual()) {
            return urlNode.asText();
        }

        if (urlNode.isObject()) {
            JsonNode nested = urlNode.get("url");
            if (nested != null && nested.isTextual()) {
                return nested.asText();
            }
        }

        return null;
    }

    private String readText(JsonNode node, String field) {
        if (node == null || node.isNull()) return null;
        JsonNode value = node.get(field);
        return value != null && !value.isNull() ? value.asText() : null;
    }

    private Long readLong(JsonNode node, String field) {
        if (node == null || node.isNull()) return null;
        JsonNode value = node.get(field);
        return value != null && value.isNumber() ? value.asLong() : null;
    }
}
