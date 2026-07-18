package com.synccloud.filesync.service.sync;

import com.synccloud.filesync.config.SyncProperties;
import com.synccloud.filesync.entity.SyncTask;
import com.synccloud.filesync.repository.FileFilterListRepository;
import com.synccloud.filesync.storage.StorageObject;
import com.synccloud.filesync.storage.StorageObjectType;
import com.synccloud.filesync.util.PathPatternMatcher;
import com.synccloud.filesync.util.SpecificFilesMatcher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 同步过滤服务
 * 负责：扩展名过滤、通配符忽略模式、文件包含策略
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncFilterService {

    private final FileFilterListRepository filterListRepository;
    private final SyncProperties syncProperties;

    /**
     * 判断是否适用115分类筛选轮换同步
     */
    public boolean isCategoryFilterApplicable(SyncTask task) {
        return Boolean.TRUE.equals(task.getCategoryFilterEnabled())
                && "CLOUD115".equalsIgnoreCase(task.getCloudAccountType())
                && task.getSyncDirection() != SyncTask.SyncDirection.UPLOAD_ONLY;
    }

    public Set<String> buildAllowedExtensions(SyncTask task) {
        Set<String> allowedExtensions = new HashSet<>();
        if (task.getFileTypeFilter() != null && !task.getFileTypeFilter().isEmpty()) {
            allowedExtensions.addAll(Arrays.asList(task.getFileTypeFilter().split(",")));
        }
        if (task.getCustomExtensions() != null && !task.getCustomExtensions().isEmpty()) {
            allowedExtensions.addAll(Arrays.asList(task.getCustomExtensions().split(",")));
        }
        allowedExtensions.removeIf(Objects::isNull);
        allowedExtensions = allowedExtensions.stream()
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
        return allowedExtensions;
    }

    public Set<String> buildExcludedExtensions(SyncTask task) {
        Set<String> excludedExtensions = new HashSet<>();
        if (task.getExcludeFileTypeFilter() != null && !task.getExcludeFileTypeFilter().isEmpty()) {
            excludedExtensions.addAll(Arrays.asList(task.getExcludeFileTypeFilter().split(",")));
        }
        if (task.getExcludeCustomExtensions() != null && !task.getExcludeCustomExtensions().isEmpty()) {
            excludedExtensions.addAll(Arrays.asList(task.getExcludeCustomExtensions().split(",")));
        }
        excludedExtensions.removeIf(Objects::isNull);
        excludedExtensions = excludedExtensions.stream()
                .map(s -> s.trim().toLowerCase())
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());
        if (excludedExtensions.contains("mp4")
                || excludedExtensions.contains("mkv")
                || excludedExtensions.contains("avi")
                || excludedExtensions.contains("mov")
                || excludedExtensions.contains("wmv")
                || excludedExtensions.contains("flv")
                || excludedExtensions.contains("rmvb")
                || excludedExtensions.contains("ts")
                || excludedExtensions.contains("webm")) {
            excludedExtensions.add("strm");
        }
        return excludedExtensions;
    }

    public Set<String> buildAllowedExtensionsFromLists(List<String> fileTypeFilter, List<String> customExtensions) {
        Set<String> allowed = new HashSet<>();
        if (fileTypeFilter != null) allowed.addAll(fileTypeFilter);
        if (customExtensions != null) allowed.addAll(customExtensions);
        Set<String> normalized = allowed.stream()
                .filter(Objects::nonNull)
                .map(s -> s.trim().toLowerCase())
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());
        if (normalized.contains("mp4")
                || normalized.contains("mkv")
                || normalized.contains("avi")
                || normalized.contains("mov")
                || normalized.contains("wmv")
                || normalized.contains("flv")
                || normalized.contains("rmvb")
                || normalized.contains("ts")
                || normalized.contains("webm")) {
            normalized.add("strm");
        }
        return normalized;
    }

    public Set<String> buildExcludedExtensionsFromLists(List<String> excludeFileTypeFilter, List<String> excludeCustomExtensions) {
        Set<String> excluded = new HashSet<>();
        if (excludeFileTypeFilter != null) excluded.addAll(excludeFileTypeFilter);
        if (excludeCustomExtensions != null) excluded.addAll(excludeCustomExtensions);
        Set<String> normalized = excluded.stream()
                .filter(Objects::nonNull)
                .map(s -> s.trim().toLowerCase())
                .filter(s -> !s.isBlank())
                .collect(Collectors.toSet());
        if (normalized.contains("mp4")
                || normalized.contains("mkv")
                || normalized.contains("avi")
                || normalized.contains("mov")
                || normalized.contains("wmv")
                || normalized.contains("flv")
                || normalized.contains("rmvb")
                || normalized.contains("ts")
                || normalized.contains("webm")) {
            normalized.add("strm");
        }
        return normalized;
    }

    public boolean shouldIncludeRelativeFile(
            String relativePath,
            Long sizeBytes,
            Set<String> allowedExtensions,
            Set<String> excludedExtensions,
            Set<String> specificRules,
            Long minBytes,
            Long maxBytes
    ) {
        if (relativePath == null || relativePath.isBlank()) return false;
        if (!SpecificFilesMatcher.matches(relativePath, specificRules)) return false;

        if (allowedExtensions != null && !allowedExtensions.isEmpty()) {
            String name = Paths.get(relativePath.replace("\\", "/")).getFileName().toString();
            int dot = name.lastIndexOf('.');
            if (dot < 0) return false;
            String ext = name.substring(dot + 1).toLowerCase();
            if (!allowedExtensions.contains(ext)) return false;
        }

        if (excludedExtensions != null && !excludedExtensions.isEmpty()) {
            String name = Paths.get(relativePath.replace("\\", "/")).getFileName().toString();
            int dot = name.lastIndexOf('.');
            if (dot >= 0) {
                String ext = name.substring(dot + 1).toLowerCase();
                if (excludedExtensions.contains(ext)) return false;
            }
        }

        if (sizeBytes != null) {
            if (minBytes != null && sizeBytes < minBytes) return false;
            if (maxBytes != null && sizeBytes > maxBytes) return false;
        }
        return true;
    }

    public boolean shouldIncludeRemoteObject(String relative, StorageObject obj, SyncTask task) {
        if (relative == null || relative.isBlank()) return false;
        if (obj == null || obj.getType() != StorageObjectType.FILE) return false;

        Set<String> allowedExtensions = buildAllowedExtensions(task);
        Set<String> excludedExtensions = buildExcludedExtensions(task);
        Set<String> rules = SpecificFilesMatcher.parseRules(task.getSpecificFiles());
        Long maxBytes = task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
        Long minBytes = task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;
        return shouldIncludeRelativeFile(relative, obj.getSize(), allowedExtensions, excludedExtensions, rules, minBytes, maxBytes);
    }

    public boolean shouldIncludeFile(String relativePath, Long fileSize, Set<String> allowedExtensions,
                                      Set<String> excludedExtensions, Set<String> specificRules,
                                      Long minBytes, Long maxBytes,
                                      List<String> includePatterns, List<String> excludePatterns) {
        // 通配符排除
        if (!excludePatterns.isEmpty() && PathPatternMatcher.matchesAnyExclude(relativePath, excludePatterns)) {
            return false;
        }
        // 通配符包含
        if (!includePatterns.isEmpty() && !PathPatternMatcher.matchesAnyInclude(relativePath, includePatterns)) {
            return false;
        }
        // 原有过滤逻辑
        return shouldIncludeRelativeFile(relativePath, fileSize, allowedExtensions, excludedExtensions, specificRules, minBytes, maxBytes);
    }

    public Map<String, Path> scanLocalFilesWithPath(String localPath, SyncTask task) throws IOException {
        Path basePath = Paths.get(localPath);
        if (!Files.exists(basePath)) {
            Files.createDirectories(basePath);
            return Collections.emptyMap();
        }

        Set<String> allowedExtensions = buildAllowedExtensions(task);
        Set<String> excludedExtensions = buildExcludedExtensions(task);
        Set<String> specificFileSet = SpecificFilesMatcher.parseRules(task.getSpecificFiles());
        Long maxFileSizeBytes = task.getMaxFileSize() != null ? task.getMaxFileSize() * 1024 * 1024 : null;
        Long minFileSizeBytes = task.getMinFileSize() != null ? task.getMinFileSize() * 1024 : null;
        List<Pattern> ignorePatterns = compileWildcardIgnorePatterns(syncProperties.getFileWatchIgnorePatterns());

        try (Stream<Path> paths = Files.walk(basePath)) {
            return paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String rel = basePath.relativize(path).toString().replace("\\", "/");
                        if (matchesIgnorePatterns(rel, path, ignorePatterns)) {
                            return false;
                        }

                        try {
                            long fileSize = Files.size(path);
                            return shouldIncludeRelativeFile(rel, fileSize, allowedExtensions, excludedExtensions, specificFileSet, minFileSizeBytes, maxFileSizeBytes);
                        } catch (IOException e) {
                            log.warn("无法获取文件大小: {}", path, e);
                            return false;
                        }
                    })
                    .collect(Collectors.toMap(
                            path -> {
                                // 返回相对路径（使用/作为分隔符）
                                Path relativePath = basePath.relativize(path);
                                return relativePath.toString().replace("\\", "/");
                            },
                            path -> path,
                            (a, b) -> a
                    ));
        }
    }

    public List<Pattern> compileWildcardIgnorePatterns(List<String> patterns) {
        if (patterns == null || patterns.isEmpty()) return List.of();
        List<Pattern> compiled = new ArrayList<>();
        for (String pattern : patterns) {
            if (pattern == null || pattern.isBlank()) continue;
            String regex = pattern
                    .replace(".", "\\.")
                    .replace("*", ".*")
                    .replace("?", ".");
            compiled.add(Pattern.compile(regex, Pattern.CASE_INSENSITIVE));
        }
        return compiled;
    }

    public boolean matchesIgnorePatterns(String relativePath, Path absolutePath, List<Pattern> patterns) {
        if (patterns == null || patterns.isEmpty()) return false;
        String fileName = absolutePath != null && absolutePath.getFileName() != null ? absolutePath.getFileName().toString() : "";
        String fullPath = absolutePath != null ? absolutePath.toString() : "";
        String rel = relativePath != null ? relativePath : "";
        for (Pattern p : patterns) {
            if (p.matcher(fileName).matches() || p.matcher(fullPath).find() || p.matcher(rel).find()) {
                return true;
            }
        }
        return false;
    }
}
