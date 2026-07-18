package com.synccloud.filesync.service.videostrm;

import com.synccloud.filesync.client.Cloud115ApiClient;
import com.synccloud.filesync.entity.VideoStrmTask;
import com.synccloud.filesync.model.videostrm.ScannedVideo;
import com.synccloud.filesync.service.DirectoryCacheService;
import com.synccloud.filesync.service.VideoStrmProgressService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class StrmScanner {
    private final Cloud115ApiClient apiClient;
    private final DirectoryCacheService directoryCacheService;
    private final VideoStrmProgressService progressService;

    public List<ScannedVideo> scanDirectory(Long taskId, String cid, String relativePath, boolean recursive,
                                            boolean includeCurrentFiles, boolean fetchPickCode, String targetAccountId) throws Exception {
        List<ScannedVideo> out = new ArrayList<>();
        scanDirectoryRecursive(taskId, cid, relativePath, recursive, out, includeCurrentFiles, fetchPickCode, targetAccountId);
        return out;
    }

    private void scanDirectoryRecursive(Long taskId, String cid, String relativePath, boolean recursive,
                                        List<ScannedVideo> out, boolean includeCurrentFiles, boolean fetchPickCode,
                                        String targetAccountId) throws Exception {
        progressService.awaitIfPaused(taskId);

        if (recursive) {
            List<Map<String, Object>> subDirs = apiClient.getDirectories(cid, targetAccountId);
            for (Map<String, Object> d : subDirs) {
                progressService.awaitIfPaused(taskId);
                String subCid = String.valueOf(d.get("fid"));
                String name = String.valueOf(d.get("fn"));
                String sanitized = sanitizePathSegment(name);
                String newRelativePath = relativePath.isEmpty() ? sanitized : (relativePath + "/" + sanitized);
                scanDirectoryRecursive(taskId, subCid, newRelativePath, true, out, true, fetchPickCode, targetAccountId);
            }
        }

        if (!includeCurrentFiles) {
            return;
        }

        int limit = 1150;
        int offset = 0;
        while (true) {
            progressService.awaitIfPaused(taskId);
            List<Map<String, Object>> files = apiClient.getFileList(cid, limit, offset, "4", null, targetAccountId);
            if (files.isEmpty()) break;
            for (Map<String, Object> f : files) {
                progressService.awaitIfPaused(taskId);
                if (!"1".equals(String.valueOf(f.get("fc")))) continue;
                ScannedVideo v = new ScannedVideo();
                v.fileId = String.valueOf(f.get("fid"));
                v.fileName = String.valueOf(f.get("fn"));
                v.pickCode = f.get("pc") != null ? String.valueOf(f.get("pc")) : null;
                v.sha1 = f.get("sha1") != null ? String.valueOf(f.get("sha1")) : null;
                v.cid = f.get("cid") != null ? String.valueOf(f.get("cid")) : cid;
                v.relativePath = relativePath;
                out.add(v);
                progressService.incScanned(taskId);
            }
            if (files.size() < limit) break;
            offset += limit;
        }
    }

    public String resolveRootCid(VideoStrmTask task) {
        String path = task.getRootPath();
        if (path == null || path.isBlank()) {
            throw new IllegalArgumentException("根目录路径未配置，请编辑任务并重新选择目录");
        }

        String targetAccountId = getTargetAccountId(task);
        if (targetAccountId != null) {
            return resolveDirectoryIdDirectly(path, targetAccountId);
        }

        try {
            return directoryCacheService.getDirectoryId(path);
        } catch (Exception e) {
            if (e instanceof IllegalArgumentException) throw (IllegalArgumentException) e;
            throw new RuntimeException("解析路径失败: " + e.getMessage(), e);
        }
    }

    public String getTargetAccountId(VideoStrmTask task) {
        Long id = task.getCloudAccountId();
        if (id == null || id == 0L) return null;
        return String.valueOf(id);
    }

    public String resolveDirectoryIdDirectly(String path, String targetAccountId) {
        if (path == null || path.isEmpty() || "/".equals(path.trim())) {
            return "0";
        }
        String normalizedPath = "/" + path.replaceAll("^/+|/+$", "");
        String[] parts = normalizedPath.replaceAll("^/+", "").split("/");
        String currentId = "0";
        try {
            for (String part : parts) {
                if (part.isEmpty()) continue;
                String directoryId = apiClient.getDirectoryIdByName(part, currentId, targetAccountId);
                if (directoryId == null) {
                    throw new IllegalArgumentException("找不到目录: " + part + " (父目录ID: " + currentId + ")");
                }
                currentId = directoryId;
            }
            return currentId;
        } catch (Exception e) {
            if (e instanceof IllegalArgumentException) throw (IllegalArgumentException) e;
            throw new RuntimeException("解析目录失败: " + e.getMessage(), e);
        }
    }

    public String buildCloudFullPath(VideoStrmTask task, String relativePath, String fileName) {
        boolean is115 = true;

        String root = task.getRootPath() == null ? "" : task.getRootPath().trim();
        root = root.replace("\\", "/");

        String rel = relativePath == null ? "" : relativePath.trim();
        rel = rel.replace("\\", "/");
        while (rel.startsWith("/")) rel = rel.substring(1);
        while (rel.endsWith("/")) rel = rel.substring(0, rel.length() - 1);

        String name = fileName == null ? "" : fileName.trim();

        if (is115) {
            if (root.isBlank() || "/".equals(root)) {
                root = "";
            } else {
                if (!root.startsWith("/")) root = "/" + root;
                while (root.endsWith("/")) root = root.substring(0, root.length() - 1);
            }
            String base = root.isBlank() ? "" : root;
            String mid = rel.isBlank() ? "" : "/" + rel;
            String full = base + mid + "/" + name;
            return full.startsWith("/") ? full : ("/" + full);
        }

        while (root.startsWith("/")) root = root.substring(1);
        while (root.endsWith("/")) root = root.substring(0, root.length() - 1);
        String base = root.isBlank() ? "" : root;
        String mid = rel.isBlank() ? "" : "/" + rel;
        if (base.isBlank()) {
            return (mid.startsWith("/") ? mid.substring(1) : mid) + (mid.isBlank() ? "" : "/") + name;
        }
        return base + mid + "/" + name;
    }

    private String sanitizePathSegment(String name) {
        return sanitizeFileName(name);
    }

    private String sanitizeFileName(String name) {
        if (name == null) return "unknown";
        return name.replaceAll("[<>:\"/\\\\|?*]", "_").trim();
    }
}
