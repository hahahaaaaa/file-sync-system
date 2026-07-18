package com.synccloud.filesync.controller;

import com.synccloud.filesync.config.SyncProperties;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.bind.annotation.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.regex.Pattern;
import java.util.regex.Matcher;

/**
 * 本地文件管理控制器
 */
@Slf4j
@RestController
@RequestMapping("/local/file")
@RequiredArgsConstructor
public class LocalFileController {

    private final SyncProperties syncProperties;
    private final SyncHistoryRepository historyRepository;

    /**
     * 获取文件列表
     * @param path 目录路径，为空时返回根目录（驱动器列表）或默认同步目录
     */
    @GetMapping("/list")
    public ApiResponse<Map<String, Object>> listFiles(
            @RequestParam(required = false) String path,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        try {
            Map<String, Object> responseData = new HashMap<>();
            List<Map<String, Object>> allFiles = new ArrayList<>();
            
            // 如果path为空，返回系统根目录（驱动器）
            if (path == null || path.trim().isEmpty() || path.equals("root")) {
                File[] roots = File.listRoots();
                if (roots != null) {
                    for (File root : roots) {
                        Map<String, Object> item = new HashMap<>();
                        item.put("name", root.getPath());
                        item.put("path", root.getPath());
                        item.put("isDir", true);
                        item.put("size", root.getTotalSpace());
                        item.put("updated", root.lastModified());
                        allFiles.add(item);
                    }
                }
            } else {
                Path dirPath = Paths.get(path);
                if (!Files.exists(dirPath)) {
                    return ApiResponse.error("目录不存在: " + path);
                }
                if (!Files.isDirectory(dirPath)) {
                    return ApiResponse.error("路径不是目录: " + path);
                }

                try (Stream<Path> stream = Files.list(dirPath)) {
                    allFiles = stream
                        .map(p -> {
                            Map<String, Object> item = new HashMap<>();
                            File f = p.toFile();
                            item.put("name", f.getName());
                            item.put("path", f.getAbsolutePath());
                            item.put("isDir", f.isDirectory());
                            item.put("size", f.length());
                            item.put("updated", f.lastModified());
                            
                            try {
                                BasicFileAttributes attrs = Files.readAttributes(p, BasicFileAttributes.class);
                                item.put("created", attrs.creationTime().toMillis());
                            } catch (IOException e) {
                                // ignore
                            }
                            
                            return item;
                        })
                        .sorted((a, b) -> {
                            // 文件夹排在前面
                            boolean dirA = (boolean) a.get("isDir");
                            boolean dirB = (boolean) b.get("isDir");
                            if (dirA && !dirB) return -1;
                            if (!dirA && dirB) return 1;
                            return ((String) a.get("name")).compareToIgnoreCase((String) b.get("name"));
                        })
                        .collect(Collectors.toList());
                }
            }

            int total = allFiles.size();
            List<Map<String, Object>> pagedList = allFiles.stream()
                    .skip(offset)
                    .limit(limit)
                    .collect(Collectors.toList());

            responseData.put("total", total);
            responseData.put("data", pagedList);
            return ApiResponse.success(responseData);
        } catch (Exception e) {
            log.error("获取本地文件列表失败", e);
            return ApiResponse.error("获取本地文件列表失败: " + e.getMessage());
        }
    }

    /**
     * 重命名文件/文件夹
     */
    @PostMapping("/rename")
    public ApiResponse<Boolean> renameFile(@RequestBody Map<String, String> request) {
        String path = request.get("path");
        String newName = request.get("newName");
        
        if (path == null || newName == null) {
            return ApiResponse.error("参数缺失");
        }
        
        try {
            Path source = Paths.get(path);
            Path target = source.resolveSibling(newName);
            
            if (Files.exists(target)) {
                return ApiResponse.error("目标文件名已存在");
            }
            
            long start = System.currentTimeMillis();
            Files.move(source, target);
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .operationType(SyncHistory.OperationType.RENAME)
                    .fileName(newName)
                    .localPath(target.toString())
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .errorMessage("oldPath=" + path)
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            return ApiResponse.success("重命名成功", true);
        } catch (Exception e) {
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .operationType(SyncHistory.OperationType.RENAME)
                    .fileName(newName)
                    .localPath(path)
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage(e.getMessage())
                    .build());
            log.error("本地重命名失败", e);
            throw new BusinessException("重命名失败: " + e.getMessage(), e);
        }
    }

    /**
     * 创建文件夹
     */
    @PostMapping("/mkdir")
    public ApiResponse<Boolean> mkdir(@RequestBody Map<String, String> request) {
        String path = request.get("path");
        String name = request.get("name");
        
        if (path == null || name == null) {
            throw new BusinessException("参数缺失");
        }
        
        try {
            Path dir = Paths.get(path, name);
            if (Files.exists(dir)) {
                throw new BusinessException("文件夹已存在");
            }
            Files.createDirectories(dir);
            // 记录为COPY类型不合适，此处不写入历史，保留扩展
            return ApiResponse.success("创建成功", true);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("创建文件夹失败", e);
            throw new BusinessException("创建文件夹失败: " + e.getMessage(), e);
        }
    }

    /**
     * 删除文件/文件夹
     */
    @PostMapping("/delete")
    public ApiResponse<Boolean> deleteFiles(@RequestBody Map<String, Object> request) {
        String pathsStr = (String) request.get("paths"); // 逗号分隔
        
        if (pathsStr == null) {
            return ApiResponse.error("参数缺失");
        }
        
        String[] paths = pathsStr.split(",");
        for (String path : paths) {
            try {
                Path p = Paths.get(path);
                if (Files.exists(p)) {
                    if (Files.isDirectory(p)) {
                        FileSystemUtils.deleteRecursively(p);
                    } else {
                        Files.delete(p);
                    }
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .operationType(SyncHistory.OperationType.DELETE_LOCAL)
                            .fileName(p.getFileName().toString())
                            .localPath(path)
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .build());
                }
            } catch (Exception e) {
                log.error("删除失败: " + path, e);
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .operationType(SyncHistory.OperationType.DELETE_LOCAL)
                        .fileName(Paths.get(path).getFileName().toString())
                        .localPath(path)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .build());
            }
        }
        
        return ApiResponse.success("删除操作完成", true);
    }
    
    /**
     * 移动文件
     */
    @PostMapping("/move")
    public ApiResponse<Boolean> moveFiles(@RequestBody Map<String, Object> request) {
        String pathsStr = (String) request.get("paths");
        String targetDir = (String) request.get("targetDir");
        
        if (pathsStr == null || targetDir == null) {
            throw new BusinessException("参数缺失");
        }
        
        String[] paths = pathsStr.split(",");
        try {
            Path targetDirPath = Paths.get(targetDir);
            if (!Files.exists(targetDirPath)) {
                Files.createDirectories(targetDirPath);
            }
            
            for (String path : paths) {
                Path source = Paths.get(path);
                Path target = targetDirPath.resolve(source.getFileName());
                // 覆盖或报错？这里选择标准移动
                long start = System.currentTimeMillis();
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .operationType(SyncHistory.OperationType.MOVE)
                        .fileName(source.getFileName().toString())
                        .localPath(target.toString())
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage("from=" + path)
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
            }
            return ApiResponse.success("移动成功", true);
        } catch (Exception e) {
            log.error("移动失败", e);
            for (String path : paths) {
                Path source = Paths.get(path);
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .operationType(SyncHistory.OperationType.MOVE)
                        .fileName(source.getFileName().toString())
                        .localPath(targetDir)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .build());
            }
            throw new BusinessException("移动失败: " + e.getMessage(), e);
        }
    }
    
    /**
     * 复制文件
     */
    @PostMapping("/copy")
    public ApiResponse<Boolean> copyFiles(@RequestBody Map<String, Object> request) {
        String pathsStr = (String) request.get("paths");
        String targetDir = (String) request.get("targetDir");
        
        if (pathsStr == null || targetDir == null) {
            throw new BusinessException("参数缺失");
        }
        
        String[] paths = pathsStr.split(",");
        try {
            Path targetDirPath = Paths.get(targetDir);
            if (!Files.exists(targetDirPath)) {
                Files.createDirectories(targetDirPath);
            }
            
            for (String path : paths) {
                Path source = Paths.get(path);
                Path target = targetDirPath.resolve(source.getFileName());
                
                if (Files.isDirectory(source)) {
                    long start = System.currentTimeMillis();
                    FileSystemUtils.copyRecursively(source, target);
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .operationType(SyncHistory.OperationType.COPY)
                            .fileName(source.getFileName().toString())
                            .localPath(target.toString())
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .errorMessage("from=" + path)
                            .durationMs(System.currentTimeMillis() - start)
                            .build());
                } else {
                    long start = System.currentTimeMillis();
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .operationType(SyncHistory.OperationType.COPY)
                            .fileName(source.getFileName().toString())
                            .localPath(target.toString())
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .errorMessage("from=" + path)
                            .durationMs(System.currentTimeMillis() - start)
                            .build());
                }
            }
            return ApiResponse.success("复制成功", true);
        } catch (Exception e) {
            log.error("复制失败", e);
            for (String path : paths) {
                Path source = Paths.get(path);
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .operationType(SyncHistory.OperationType.COPY)
                        .fileName(source.getFileName().toString())
                        .localPath(targetDir)
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .build());
            }
            throw new BusinessException("复制失败: " + e.getMessage(), e);
        }
    }
    
    /**
     * 视频文件扩展名集合
     */
    private static final Set<String> VIDEO_EXTENSIONS = new HashSet<>(Arrays.asList(
            "mp4", "avi", "mkv", "mov", "wmv", "flv", "rmvb", "rm",
            "mpeg", "mpg", "m4v", "3gp", "3g2", "webm", "vob", "ogv",
            "ts", "m2ts", "mts", "f4v", "swf", "asf", "divx", "xvid"
    ));

    /**
     * 提取视频文件：递归扫描选中目录的子目录，将所有视频文件移动到选中目录根层，
     * 重命名为视频文件所在的直接父目录名，冲突时自动加 _1, _2 序号。
     */
    @PostMapping("/extract-videos")
    public ApiResponse<Map<String, Object>> extractVideos(@RequestBody Map<String, Object> request) {
        String path = (String) request.get("path");
        Boolean deleteEmptyDirs = request.get("deleteEmptyDirs") != null
                ? (Boolean) request.get("deleteEmptyDirs") : true;

        if (path == null || path.trim().isEmpty()) {
            throw new BusinessException("参数缺失：path");
        }

        Path targetDir = Paths.get(path);
        if (!Files.exists(targetDir) || !Files.isDirectory(targetDir)) {
            throw new BusinessException("目录不存在: " + path);
        }

        long startTime = System.currentTimeMillis();
        int totalFound = 0;
        int movedCount = 0;
        int skippedCount = 0;
        int deletedDirs = 0;
        List<Long> historyIds = new ArrayList<>();

        try {
            // 递归查找所有视频文件（排除目标目录根层的文件）
            List<Path> videoFiles;
            try (Stream<Path> walkStream = Files.walk(targetDir)) {
                videoFiles = walkStream
                        .filter(Files::isRegularFile)
                        .filter(p -> !p.getParent().equals(targetDir)) // 排除已在根层的
                        .filter(p -> {
                            String name = p.getFileName().toString();
                            int dotIdx = name.lastIndexOf('.');
                            if (dotIdx < 0) return false;
                            String ext = name.substring(dotIdx + 1).toLowerCase();
                            return VIDEO_EXTENSIONS.contains(ext);
                        })
                        .collect(Collectors.toList());
            }

            totalFound = videoFiles.size();

            // 用于跟踪已用的文件名，处理冲突
            Set<String> usedNames = new HashSet<>();
            // 先收集目标目录现有文件名
            try (Stream<Path> existingFiles = Files.list(targetDir)) {
                existingFiles
                        .filter(Files::isRegularFile)
                        .forEach(p -> usedNames.add(p.getFileName().toString().toLowerCase()));
            }

            for (Path videoFile : videoFiles) {
                try {
                    String originalName = videoFile.getFileName().toString();
                    int dotIdx = originalName.lastIndexOf('.');
                    String ext = originalName.substring(dotIdx); // 包含点号，如 .mkv

                    // 使用直接父目录名作为新文件名
                    String parentDirName = videoFile.getParent().getFileName().toString();
                    String newName = parentDirName + ext;

                    // 冲突处理：加 _1, _2 序号
                    String finalName = newName;
                    int counter = 1;
                    while (usedNames.contains(finalName.toLowerCase())) {
                        finalName = parentDirName + "_" + counter + ext;
                        counter++;
                    }
                    usedNames.add(finalName.toLowerCase());

                    Path destination = targetDir.resolve(finalName);
                    long moveStart = System.currentTimeMillis();
                    Files.move(videoFile, destination, StandardCopyOption.REPLACE_EXISTING);

                    SyncHistory history = historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .operationType(SyncHistory.OperationType.MOVE)
                            .fileName(finalName)
                            .localPath(destination.toString())
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .errorMessage("oldPath=" + videoFile.toString())
                            .durationMs(System.currentTimeMillis() - moveStart)
                            .build());
                    historyIds.add(history.getId());
                    movedCount++;
                } catch (Exception e) {
                    skippedCount++;
                    log.error("移动视频文件失败: {}", videoFile, e);
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .operationType(SyncHistory.OperationType.MOVE)
                            .fileName(videoFile.getFileName().toString())
                            .localPath(videoFile.toString())
                            .status(SyncHistory.OperationStatus.FAILED)
                            .errorMessage(e.getMessage())
                            .build());
                }
            }

            // 删除空的子目录（从最深层开始）
            if (Boolean.TRUE.equals(deleteEmptyDirs)) {
                deletedDirs = deleteEmptyDirectories(targetDir);
            }

        } catch (IOException e) {
            log.error("提取视频文件失败", e);
            throw new BusinessException("提取视频文件失败: " + e.getMessage(), e);
        }

        Map<String, Object> result = new HashMap<>();
        result.put("totalFound", totalFound);
        result.put("movedCount", movedCount);
        result.put("skippedCount", skippedCount);
        result.put("deletedDirs", deletedDirs);
        result.put("historyIds", historyIds);
        result.put("durationMs", System.currentTimeMillis() - startTime);
        return ApiResponse.success(result);
    }

    /**
     * 回滚提取视频文件操作
     */
    @PostMapping("/rollback-extract-videos")
    public ApiResponse<Map<String, Object>> rollbackExtractVideos(@RequestBody Map<String, Object> request) {
        Object idsObj = request.get("history_ids");
        if (!(idsObj instanceof List<?>)) {
            return ApiResponse.error("参数缺失");
        }
        List<?> rawIds = (List<?>) idsObj;
        if (rawIds.isEmpty()) {
            return ApiResponse.error("参数缺失");
        }
        List<Long> historyIds = new ArrayList<>();
        for (Object o : rawIds) {
            if (o instanceof Number) {
                historyIds.add(((Number) o).longValue());
            } else if (o instanceof String) {
                try { historyIds.add(Long.parseLong((String) o)); } catch (Exception ignored) {}
            }
        }
        if (historyIds.isEmpty()) {
            return ApiResponse.error("参数缺失");
        }

        List<SyncHistory> histories = historyRepository.findAllById(historyIds);
        // 按时间倒序回滚
        histories.sort((a, b) -> b.getOperationTime().compareTo(a.getOperationTime()));

        int successCount = 0;
        int failCount = 0;

        for (SyncHistory h : histories) {
            try {
                if (h.getOperationType() != SyncHistory.OperationType.MOVE) continue;
                if (h.getStatus() != SyncHistory.OperationStatus.SUCCESS) continue;

                String oldPath = null;
                if (h.getErrorMessage() != null) {
                    Matcher m = Pattern.compile("oldPath=(.+)").matcher(h.getErrorMessage());
                    if (m.find()) {
                        oldPath = m.group(1);
                    }
                }
                if (oldPath == null || oldPath.isEmpty()) {
                    failCount++;
                    continue;
                }

                Path source = Paths.get(h.getLocalPath());
                Path target = Paths.get(oldPath);

                if (!Files.exists(source)) {
                    failCount++;
                    continue;
                }

                // 确保父目录存在
                if (!Files.exists(target.getParent())) {
                    Files.createDirectories(target.getParent());
                }

                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
                successCount++;
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .operationType(SyncHistory.OperationType.MOVE)
                        .fileName(target.getFileName().toString())
                        .localPath(target.toString())
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .errorMessage("Rollback from " + h.getLocalPath())
                        .build());
            } catch (Exception e) {
                failCount++;
                log.error("回滚失败 history {}", h.getId(), e);
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("success", successCount);
        result.put("failed", failCount);
        return ApiResponse.success(result);
    }

    /**
     * 递归删除空目录（从最深层开始，不删除根目录本身）
     */
    private int deleteEmptyDirectories(Path root) {
        int count = 0;
        try {
            // 收集所有子目录，按深度倒序排列
            List<Path> dirs;
            try (Stream<Path> walkStream = Files.walk(root)) {
                dirs = walkStream
                        .filter(Files::isDirectory)
                        .filter(p -> !p.equals(root))
                        .sorted(Comparator.comparingInt(Path::getNameCount).reversed())
                        .collect(Collectors.toList());
            }
            for (Path dir : dirs) {
                try (Stream<Path> children = Files.list(dir)) {
                    if (children.findFirst().isEmpty()) {
                        Files.delete(dir);
                        count++;
                    }
                }
            }
        } catch (IOException e) {
            log.error("清理空目录失败", e);
        }
        return count;
    }

    @PostMapping("/rollback-rename")
    public ApiResponse<Boolean> rollbackRename(@RequestBody Map<String, String> request) {
        String path = request.get("path");
        if (path == null || path.isEmpty()) {
            return ApiResponse.error("参数缺失");
        }
        try {
            SyncHistory last = historyRepository.findTopByOperationTypeAndLocalPathOrderByOperationTimeDesc(SyncHistory.OperationType.RENAME, path);
            if (last == null || last.getErrorMessage() == null) {
                return ApiResponse.error("未找到可回滚记录");
            }
            String oldPath = null;
            Matcher m = Pattern.compile("oldPath=(.+)").matcher(last.getErrorMessage());
            if (m.find()) {
                oldPath = m.group(1);
            }
            if (oldPath == null || oldPath.isEmpty()) {
                return ApiResponse.error("未找到旧路径");
            }
            Path source = Paths.get(path);
            Path target = Paths.get(oldPath);
            if (!Files.exists(source)) {
                return ApiResponse.error("当前路径不存在");
            }
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            return ApiResponse.success("回滚成功", true);
        } catch (Exception e) {
            return ApiResponse.error("回滚失败: " + e.getMessage());
        }
    }

    @PostMapping("/rollback-batch")
    public ApiResponse<Map<String, Object>> rollbackBatch(@RequestBody Map<String, Object> request) {
        Object idsObj = request.get("history_ids");
        if (!(idsObj instanceof List<?>)) {
            return ApiResponse.error("参数缺失");
        }
        List<?> rawIds = (List<?>) idsObj;
        if (rawIds.isEmpty()) {
            return ApiResponse.error("参数缺失");
        }
        List<Long> historyIds = new ArrayList<>();
        for (Object o : rawIds) {
            if (o instanceof Number) {
                historyIds.add(((Number) o).longValue());
            } else if (o instanceof String) {
                try { historyIds.add(Long.parseLong((String) o)); } catch (Exception ignored) {}
            }
        }
        if (historyIds.isEmpty()) {
            return ApiResponse.error("参数缺失");
        }
        List<SyncHistory> histories = historyRepository.findAllById(historyIds);
        histories.sort((a, b) -> b.getOperationTime().compareTo(a.getOperationTime()));
        
        int successCount = 0;
        int failCount = 0;
        
        for (SyncHistory h : histories) {
            try {
                if (h.getOperationType() != SyncHistory.OperationType.RENAME) continue;
                
                String oldPath = null;
                if (h.getErrorMessage() != null) {
                    Matcher m = Pattern.compile("oldPath=(.+)").matcher(h.getErrorMessage());
                    if (m.find()) {
                        oldPath = m.group(1);
                    }
                }
                
                if (oldPath == null || oldPath.isEmpty()) {
                    failCount++;
                    continue;
                }
                
                Path source = Paths.get(h.getLocalPath());
                Path target = Paths.get(oldPath);
                
                if (Files.exists(source)) {
                    Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
                    successCount++;
                    // Log rollback
                    historyRepository.save(SyncHistory.builder()
                            .syncTaskId(0L)
                            .operationType(SyncHistory.OperationType.RENAME)
                            .fileName(target.getFileName().toString())
                            .localPath(target.toString())
                            .status(SyncHistory.OperationStatus.SUCCESS)
                            .errorMessage("Rollback from " + h.getLocalPath())
                            .build());
                } else {
                    failCount++;
                }
            } catch (Exception e) {
                failCount++;
                log.error("Rollback failed for history " + h.getId(), e);
            }
        }
        
        Map<String, Object> result = new HashMap<>();
        result.put("success", successCount);
        result.put("failed", failCount);
        return ApiResponse.success(result);
    }
}
