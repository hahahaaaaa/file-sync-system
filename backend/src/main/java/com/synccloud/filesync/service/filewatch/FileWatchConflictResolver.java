package com.synccloud.filesync.service.filewatch;

import com.synccloud.filesync.entity.CloudAccount;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.storage.StorageProviderClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 文件监控冲突检测与命名解析器
 */
@Slf4j
@Service
public class FileWatchConflictResolver {

    private static final DateTimeFormatter CONFLICT_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss");

    /**
     * 检查文件是否匹配类型筛选
     */
    public boolean matchesFileTypeFilter(SyncTask task, Path filePath) {
        if (task.getFileTypeFilter() == null || task.getFileTypeFilter().isEmpty()) {
            return true;
        }

        String fileName = filePath.getFileName().toString();
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex < 0) {
            return false;
        }

        String ext = fileName.substring(dotIndex + 1).toLowerCase();
        Set<String> allowedExtensions = new HashSet<>(Arrays.asList(task.getFileTypeFilter().split(",")));

        if (task.getCustomExtensions() != null && !task.getCustomExtensions().isEmpty()) {
            allowedExtensions.addAll(Arrays.asList(task.getCustomExtensions().split(",")));
        }

        allowedExtensions = allowedExtensions.stream()
                .filter(Objects::nonNull)
                .map(s -> s.trim().toLowerCase())
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());

        if (allowedExtensions.contains("mp4")
                || allowedExtensions.contains("mkv")
                || allowedExtensions.contains("avi")
                || allowedExtensions.contains("mov")
                || allowedExtensions.contains("wmv")
                || allowedExtensions.contains("flv")
                || allowedExtensions.contains("rmvb")
                || allowedExtensions.contains("ts")
                || allowedExtensions.contains("webm")) {
            allowedExtensions.add("strm");
        }

        return allowedExtensions.contains(ext);
    }

    /**
     * 检查文件是否符合大小限制
     */
    public boolean matchesFileSizeLimit(SyncTask task, Path filePath) {
        try {
            long fileSize = Files.size(filePath);

            if (task.getMinFileSize() != null) {
                long minBytes = task.getMinFileSize() * 1024;
                if (fileSize < minBytes) {
                    log.debug("文件 {} 大小 {}KB 小于最小限制 {}KB，忽略",
                            filePath.getFileName(), fileSize / 1024, task.getMinFileSize());
                    return false;
                }
            }

            if (task.getMaxFileSize() != null) {
                long maxBytes = task.getMaxFileSize() * 1024 * 1024;
                if (fileSize > maxBytes) {
                    log.info("文件 {} 大小 {}MB 超过最大限制 {}MB，忽略",
                            filePath.getFileName(), fileSize / 1024 / 1024, task.getMaxFileSize());
                    return false;
                }
            }

            return true;
        } catch (IOException e) {
            log.warn("无法获取文件大小: {}", filePath, e);
            return false;
        }
    }

    /**
     * 生成云端冲突文件名（115网盘）
     */
    public String generateCloudConflictFileName(String originalFileName, List<Map<String, Object>> existingFiles) {
        String dateStr = LocalDateTime.now().format(CONFLICT_DATE_FORMAT);

        int dotIndex = originalFileName.lastIndexOf('.');
        String baseName = dotIndex > 0 ? originalFileName.substring(0, dotIndex) : originalFileName;
        String extension = dotIndex > 0 ? originalFileName.substring(dotIndex) : "";

        Set<String> existingNames = new HashSet<>();
        if (existingFiles != null) {
            for (Map<String, Object> f : existingFiles) {
                Object fn = f.get("fn");
                if (fn != null) existingNames.add(String.valueOf(fn));
            }
        }

        String candidate = baseName + " (冲突副本 " + dateStr + ")" + extension;
        if (!existingNames.contains(candidate)) {
            return candidate;
        }
        for (int i = 1; ; i++) {
            candidate = baseName + " (冲突副本 " + dateStr + ") (" + i + ")" + extension;
            if (!existingNames.contains(candidate)) {
                return candidate;
            }
        }
    }

    /**
     * 生成对象存储冲突Key
     */
    public String generateObjectStorageConflictKey(String originalKey, StorageProviderClient client, CloudAccount account) {
        String key = originalKey != null ? originalKey : "";
        String dir = "";
        String name = key;
        int slash = key.lastIndexOf('/');
        if (slash >= 0) {
            dir = key.substring(0, slash + 1);
            name = key.substring(slash + 1);
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        String dateStr = LocalDateTime.now().format(CONFLICT_DATE_FORMAT);
        for (int i = 0; i < 50; i++) {
            String suffix = i == 0 ? "" : " (" + i + ")";
            String candidateName = base + " (冲突副本 " + dateStr + ")" + suffix + ext;
            String candidateKey = dir + candidateName;
            try {
                client.head(account, candidateKey);
            } catch (Exception e) {
                return candidateKey;
            }
        }
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm-ss"));
        return dir + base + " (冲突副本 " + ts + ")" + ext;
    }
}
