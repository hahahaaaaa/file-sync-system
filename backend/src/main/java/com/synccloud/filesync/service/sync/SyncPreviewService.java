package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.dto.SyncPreviewDTO;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.service.CloudAccountService;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.storage.StorageClientFactory;
import com.synccloud.filesync.util.PathPatternMatcher;
import com.synccloud.filesync.util.SpecificFilesMatcher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 同步预览服务
 * 负责：计算同步预览结果（add/update/delete/conflict）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncPreviewService {

    private final SyncTaskService syncTaskService;
    private final SyncFilterService syncFilterService;
    private final StorageClientFactory storageClientFactory;
    private final CloudAccountService cloudAccountService;
    private final DirectoryCacheService directoryCacheService;
    private final Cloud115ApiClient apiClient;
    private final SyncBlacklistService syncBlacklistService;

    /**
     * 预览同步操作（不执行实际传输）
     */
    public SyncPreviewDTO previewSync(Long taskId) {
        SyncTask task = syncTaskService.getTask(taskId)
                .orElseThrow(() -> new BusinessException("任务不存在: " + taskId));

        List<SyncPreviewDTO.PreviewFileItem> toUpload = new ArrayList<>();
        List<SyncPreviewDTO.PreviewFileItem> toDownload = new ArrayList<>();
        List<SyncPreviewDTO.PreviewFileItem> toDelete = new ArrayList<>();
        List<SyncPreviewDTO.PreviewFileItem> toSkip = new ArrayList<>();

        try {
            Set<String> blacklistFileIds = syncBlacklistService.buildBlacklistForTask(taskId);
            Set<String> allowedExtensions = syncFilterService.buildAllowedExtensions(task);
            Set<String> excludedExtensions = syncFilterService.buildExcludedExtensions(task);
            Set<String> specificRules = SpecificFilesMatcher.parseRules(task.getSpecificFiles());
            Long maxBytes = task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
            Long minBytes = task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;
            List<String> includePatterns = PathPatternMatcher.parsePatterns(task.getIncludePatterns());
            List<String> excludePatterns = PathPatternMatcher.parsePatterns(task.getExcludePatterns());

            // 扫描本地文件
            Map<String, Path> localFiles = new HashMap<>();
            Path localDir = Paths.get(task.getLocalPath());
            if (Files.exists(localDir)) {
                Files.walkFileTree(localDir, new java.nio.file.SimpleFileVisitor<Path>() {
                    @Override
                    public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attrs) {
                        String rel = localDir.relativize(file).toString().replace("\\", "/");
                        localFiles.put(rel, file);
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                    @Override
                    public java.nio.file.FileVisitResult visitFileFailed(Path file, java.io.IOException exc) {
                        return java.nio.file.FileVisitResult.CONTINUE;
                    }
                });
            }

            // 扫描云端文件
            List<Map<String, Object>> cloudFiles = new ArrayList<>();
            boolean categoryFilterMode = syncFilterService.isCategoryFilterApplicable(task);
            try {
                String cid = directoryCacheService.getDirectoryId(task.getCloudPath());
                if (cid != null && !cid.isBlank()) {
                    if (categoryFilterMode) {
                        cloudFiles.addAll(resolveTargetCloudFiles(task, cid));
                    } else {
                        List<Map<String, Object>> videos = apiClient.getVideosByDirectory(cid, 1150);
                        cloudFiles.addAll(videos);
                    }
                }
            } catch (Exception e) {
                log.warn("预览：扫描云端目录失败: {}", task.getCloudPath(), e);
            }

            // 对比分析
            if (task.getSyncDirection() == SyncTask.SyncDirection.DOWNLOAD_ONLY || task.getSyncDirection() == SyncTask.SyncDirection.BIDIRECTIONAL) {
                for (Map<String, Object> cloudFile : cloudFiles) {
                    String fileId = (String) cloudFile.get("fid");
                    String fileName = (String) cloudFile.get("fn");
                    Long fileSize = (Long) cloudFile.get("fs");
                    String relativePath = (String) cloudFile.get("file_path");
                    if (relativePath == null || relativePath.isBlank()) relativePath = fileName;
                    String fullRelativePath = relativePath.replace("\\", "/");

                    if (blacklistFileIds.contains(fileId)) {
                        toSkip.add(SyncPreviewDTO.PreviewFileItem.builder()
                                .fileName(fileName).filePath(fullRelativePath).fileSize(fileSize)
                                .source("CLOUD").reason("在黑名单中").build());
                        continue;
                    }
                    if (!syncFilterService.shouldIncludeFile(fullRelativePath, fileSize, allowedExtensions, excludedExtensions, specificRules, minBytes, maxBytes, includePatterns, excludePatterns)) {
                        toSkip.add(SyncPreviewDTO.PreviewFileItem.builder()
                                .fileName(fileName).filePath(fullRelativePath).fileSize(fileSize)
                                .source("CLOUD").reason("被过滤规则排除").build());
                        continue;
                    }
                    if (localFiles.containsKey(fullRelativePath)) {
                        toSkip.add(SyncPreviewDTO.PreviewFileItem.builder()
                                .fileName(fileName).filePath(fullRelativePath).fileSize(fileSize)
                                .source("CLOUD").reason("本地已存在").build());
                    } else {
                        toDownload.add(SyncPreviewDTO.PreviewFileItem.builder()
                                .fileName(fileName).filePath(fullRelativePath).fileSize(fileSize)
                                .source("CLOUD").build());
                    }
                }
            }

            if (!categoryFilterMode && (task.getSyncDirection() == SyncTask.SyncDirection.UPLOAD_ONLY || task.getSyncDirection() == SyncTask.SyncDirection.BIDIRECTIONAL)) {
                Set<String> cloudFileNames = cloudFiles.stream()
                        .map(f -> {
                            String rp = (String) f.get("file_path");
                            return rp != null && !rp.isBlank() ? rp : (String) f.get("fn");
                        })
                        .filter(Objects::nonNull)
                        .map(p -> p.replace("\\", "/"))
                        .collect(Collectors.toSet());

                for (Map.Entry<String, Path> entry : localFiles.entrySet()) {
                    String relPath = entry.getKey();
                    Path localFile = entry.getValue();
                    long fileSize;
                    try { fileSize = Files.size(localFile); } catch (IOException e) { continue; }

                    if (!syncFilterService.shouldIncludeFile(relPath, fileSize, allowedExtensions, excludedExtensions, specificRules, minBytes, maxBytes, includePatterns, excludePatterns)) {
                        toSkip.add(SyncPreviewDTO.PreviewFileItem.builder()
                                .fileName(localFile.getFileName().toString()).filePath(relPath).fileSize(fileSize)
                                .source("LOCAL").reason("被过滤规则排除").build());
                        continue;
                    }
                    if (!cloudFileNames.contains(relPath)) {
                        toUpload.add(SyncPreviewDTO.PreviewFileItem.builder()
                                .fileName(localFile.getFileName().toString()).filePath(relPath).fileSize(fileSize)
                                .source("LOCAL").build());
                    } else {
                        toSkip.add(SyncPreviewDTO.PreviewFileItem.builder()
                                .fileName(localFile.getFileName().toString()).filePath(relPath).fileSize(fileSize)
                                .source("LOCAL").reason("云端已存在").build());
                    }
                }
            }

            if (categoryFilterMode) {
                // 分类轮换删除预览
                if (task.getSyncDirection() == SyncTask.SyncDirection.DOWNLOAD_ONLY || task.getSyncDirection() == SyncTask.SyncDirection.BIDIRECTIONAL) {
                    Set<String> keepNames = cloudFiles.stream()
                            .map(f -> {
                                String rp = (String) f.get("file_path");
                                return rp != null && !rp.isBlank() ? rp.replace("\\", "/") : (String) f.get("fn");
                            })
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet());
                    for (String localPathKey : localFiles.keySet()) {
                        if (!keepNames.contains(localPathKey)) {
                            long fileSize;
                            try { fileSize = Files.size(localFiles.get(localPathKey)); } catch (IOException e) { fileSize = 0; }
                            toDelete.add(SyncPreviewDTO.PreviewFileItem.builder()
                                    .fileName(Paths.get(localPathKey).getFileName().toString()).filePath(localPathKey)
                                    .fileSize(fileSize)
                                    .source("LOCAL").reason("分类轮换：超出保留范围").build());
                        }
                    }
                }
            } else if (task.isDeleteSyncEnabled()) {
                if (task.getSyncDirection() == SyncTask.SyncDirection.DOWNLOAD_ONLY || task.getSyncDirection() == SyncTask.SyncDirection.BIDIRECTIONAL) {
                    Set<String> cloudNames = cloudFiles.stream()
                            .map(f -> {
                                String rp = (String) f.get("file_path");
                                return rp != null && !rp.isBlank() ? rp : (String) f.get("fn");
                            })
                            .filter(Objects::nonNull).map(p -> p.replace("\\", "/")).collect(Collectors.toSet());
                    for (String localPathKey : localFiles.keySet()) {
                        if (!cloudNames.contains(localPathKey) && !blacklistFileIds.contains("local_" + localPathKey.hashCode())) {
                            long fileSize;
                            try { fileSize = Files.size(localFiles.get(localPathKey)); } catch (IOException e) { fileSize = 0; }
                            toDelete.add(SyncPreviewDTO.PreviewFileItem.builder()
                                    .fileName(Paths.get(localPathKey).getFileName().toString()).filePath(localPathKey)
                                    .fileSize(fileSize)
                                    .source("LOCAL").reason("云端不存在").build());
                        }
                    }
                }
            }

        } catch (Exception e) {
            log.error("预览同步失败", e);
            throw new BusinessException("预览失败: " + e.getMessage());
        }

        long uploadBytes = toUpload.stream().mapToLong(f -> f.getFileSize() != null ? f.getFileSize() : 0).sum();
        long downloadBytes = toDownload.stream().mapToLong(f -> f.getFileSize() != null ? f.getFileSize() : 0).sum();
        long deleteBytes = toDelete.stream().mapToLong(f -> f.getFileSize() != null ? f.getFileSize() : 0).sum();

        return SyncPreviewDTO.builder()
                .taskId(taskId)
                .taskName(task.getTaskName())
                .toUpload(toUpload)
                .toDownload(toDownload)
                .toDelete(toDelete)
                .toSkip(toSkip)
                .stats(SyncPreviewDTO.PreviewStats.builder()
                        .uploadCount(toUpload.size())
                        .downloadCount(toDownload.size())
                        .deleteCount(toDelete.size())
                        .skipCount(toSkip.size())
                        .uploadBytes(uploadBytes)
                        .downloadBytes(downloadBytes)
                        .deleteBytes(deleteBytes)
                        .build())
                .build();
    }

    /**
     * 解析115分类筛选下应该保留的云端文件集合
     */
    private List<Map<String, Object>> resolveTargetCloudFiles(SyncTask task, String cloudDirectoryId) throws Exception {
        String categoryCode = task.getCategoryCode() != null && !task.getCategoryCode().isBlank()
                ? task.getCategoryCode() : "4";
        String sortField = task.getCategorySortField() != null && !task.getCategorySortField().isBlank()
                ? task.getCategorySortField() : "user_utime";
        String sortAsc = Boolean.TRUE.equals(task.getCategorySortAsc()) ? "1" : "0";

        Set<String> allowedExtensions = syncFilterService.buildAllowedExtensions(task);
        Set<String> excludedExtensions = syncFilterService.buildExcludedExtensions(task);
        Set<String> specificRules = SpecificFilesMatcher.parseRules(task.getSpecificFiles());
        Long maxBytes = task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
        Long minBytes = task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;
        List<String> includePatterns = toStringList(task.getIncludePatterns());
        List<String> excludePatterns = toStringList(task.getExcludePatterns());

        Set<String> blacklistFileIds = syncBlacklistService.getBlacklist().stream()
                .map(com.synccloud.filesync.entity.FileFilterList::getFileId)
                .collect(Collectors.toSet());

        // 提前计算终止条件，避免拉取全量分页
        Long targetCount = null;
        Long targetSizeBytes = null;
        if (task.getCategoryFilterType() == SyncTask.CategoryFilterType.COUNT) {
            targetCount = task.getCategoryLimitValue() != null ? task.getCategoryLimitValue() : 0;
        } else if (task.getCategoryFilterType() == SyncTask.CategoryFilterType.SIZE) {
            targetSizeBytes = task.getCategoryLimitValue() != null
                    ? task.getCategoryLimitValue() * 1024L * 1024L * 1024L : 0;
        }

        List<Map<String, Object>> filteredFiles = new ArrayList<>();
        int limit = 1150;
        int offset = 0;
        long accumulatedSize = 0;
        boolean needMorePages = true;

        while (needMorePages) {
            List<Map<String, Object>> page = apiClient.getCategoryFileList(
                    cloudDirectoryId, categoryCode, sortField, sortAsc, limit, offset, null);
            if (page == null || page.isEmpty()) {
                break;
            }

            for (Map<String, Object> file : page) {
                String fileId = (String) file.get("fid");
                String fileName = (String) file.get("fn");
                Long fileSize = (Long) file.get("fs");

                if (blacklistFileIds.contains(fileId)) continue;
                if (!syncFilterService.shouldIncludeFile(fileName, fileSize, allowedExtensions, excludedExtensions,
                        specificRules, minBytes, maxBytes, includePatterns, excludePatterns)) continue;

                filteredFiles.add(file);

                // COUNT 模式：达到目标数量即可提前终止
                if (targetCount != null && filteredFiles.size() >= targetCount) {
                    needMorePages = false;
                    break;
                }

                // SIZE 模式：边过滤边累加，达到目标大小即可终止
                if (targetSizeBytes != null) {
                    long size = fileSize != null ? fileSize : 0;
                    // 顺延逻辑：跳过放不下的文件，但继续尝试后续文件
                    if (accumulatedSize + size > targetSizeBytes && accumulatedSize > 0) {
                        continue;
                    }
                    accumulatedSize += size;
                    if (accumulatedSize >= targetSizeBytes) {
                        needMorePages = false;
                        break;
                    }
                }
            }

            if (page.size() < limit) {
                break;
            }
            offset += limit;
        }

        // 115 API 在同时指定 type（分类筛选）和 o（排序字段）时，排序可能不生效
        // 此处做本地兜底排序，确保结果按预期顺序排列
        String sortKey = "upt"; // user_utime 默认对应 upt
        if ("file_size".equals(sortField)) sortKey = "fs";
        else if ("file_name".equals(sortField)) sortKey = "fn";

        final String finalSortKey = sortKey;
        filteredFiles.sort((a, b) -> {
            Object valA = a.get(finalSortKey);
            Object valB = b.get(finalSortKey);
            long vA = valA instanceof Number ? ((Number) valA).longValue() : 0;
            long vB = valB instanceof Number ? ((Number) valB).longValue() : 0;
            if ("file_name".equals(sortField)) {
                String sA = valA != null ? valA.toString() : "";
                String sB = valB != null ? valB.toString() : "";
                return "1".equals(sortAsc) ? sA.compareTo(sB) : sB.compareTo(sA);
            }
            return "1".equals(sortAsc) ? Long.compare(vA, vB) : Long.compare(vB, vA);
        });

        // 应用 COUNT / SIZE 限制（在分页已提前终止的情况下，这里只起兜底作用）
        List<Map<String, Object>> result = new ArrayList<>();
        if (task.getCategoryFilterType() == SyncTask.CategoryFilterType.COUNT) {
            long count = targetCount != null ? targetCount : 0;
            for (int i = 0; i < filteredFiles.size() && i < count; i++) {
                result.add(filteredFiles.get(i));
            }
        } else if (task.getCategoryFilterType() == SyncTask.CategoryFilterType.SIZE) {
            long limitBytes = targetSizeBytes != null ? targetSizeBytes : 0;
            long accumulated = 0;
            for (Map<String, Object> file : filteredFiles) {
                Long fileSize = (Long) file.get("fs");
                long size = fileSize != null ? fileSize : 0;
                if (accumulated + size > limitBytes && accumulated > 0) {
                    // 顺延：当前文件放不下，尝试后续文件
                    continue;
                }
                accumulated += size;
                result.add(file);
                if (accumulated >= limitBytes) {
                    break;
                }
            }
        } else {
            result.addAll(filteredFiles);
        }

        log.info("115分类轮换解析完成：任务={}, 分类={}, 过滤后={}, 保留={}, 类型={}, 限制值={}",
                task.getTaskName(), categoryCode, filteredFiles.size(), result.size(),
                task.getCategoryFilterType(), task.getCategoryLimitValue());
        return result;
    }

    private List<String> toStringList(Object value) {
        if (value == null) return List.of();
        if (value instanceof List<?> list) {
            return list.stream()
                    .filter(Objects::nonNull)
                    .map(String::valueOf)
                    .map(String::trim)
                    .filter(s -> !s.isBlank())
                    .toList();
        }
        String s = String.valueOf(value).trim();
        if (s.isBlank()) return List.of();
        return List.of(s);
    }
}
