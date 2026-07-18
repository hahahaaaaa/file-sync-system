package com.synccloud.filesync.service.duplicate;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 本地重复文件扫描器
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LocalDuplicateScanner implements DuplicateScanner {

    private final DuplicateHashService hashService;

    @Override
    public List<Map<String, Object>> scan(ScanContext context) {
        List<Map<String, Object>> allFiles = new ArrayList<>();
        List<String> directories = context.getDirectories();
        if (directories == null || directories.isEmpty()) {
            return allFiles;
        }

        if (context.getProgress() != null) {
            context.getProgress().setCurrentPhase("扫描本地文件...");
        }
        context.broadcastProgress();

        Set<String> allowed = hashService.buildExtensionSet(context.getTypes(), context.getSuffixes());

        for (String localDir : directories) {
            context.checkStop();
            List<Map<String, Object>> localFiles = scanLocalDirectory(localDir, allowed, context);
            allFiles.addAll(localFiles);
            int current = context.getScannedCount().addAndGet(localFiles.size());
            if (context.getProgress() != null) {
                context.getProgress().setScannedFiles(current);
            }
            context.broadcastProgress();
        }

        return allFiles;
    }

    private List<Map<String, Object>> scanLocalDirectory(String directoryPath, Set<String> allowedExtensions, ScanContext context) {
        List<Map<String, Object>> files = new ArrayList<>();
        Path dir = Paths.get(directoryPath);

        if (!Files.exists(dir)) {
            log.warn("本地目录不存在: {}", directoryPath);
            return files;
        }

        try {
            Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (context.getStopRequested() != null && context.getStopRequested().get()) {
                        return FileVisitResult.TERMINATE;
                    }
                    String fileName = file.getFileName().toString();
                    String ext = "";
                    int dotIndex = fileName.lastIndexOf('.');
                    if (dotIndex > 0) {
                        ext = fileName.substring(dotIndex + 1).toLowerCase();
                    }

                    Set<String> allowed = allowedExtensions == null || allowedExtensions.isEmpty()
                            ? hashService.defaultVideoExt()
                            : allowedExtensions;
                    if (allowed.contains(ext)) {
                        Map<String, Object> fileInfo = new HashMap<>();
                        fileInfo.put("fid", "local_" + file.toString().hashCode());
                        fileInfo.put("fn", fileName);
                        fileInfo.put("fs", attrs.size());
                        fileInfo.put("source", "LOCAL");
                        fileInfo.put("localPath", file.toString());
                        fileInfo.put("fc", "1");
                        files.add(fileInfo);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    log.warn("无法访问文件: {}", file);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.error("扫描本地目录失败: {}", directoryPath, e);
        }

        log.info("本地目录 {} 中找到 {} 个视频文件", directoryPath, files.size());
        return files;
    }
}
