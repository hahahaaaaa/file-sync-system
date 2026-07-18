package com.synccloud.filesync.model.cache;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 目录树缓存工具类
 */
public final class CacheUtils {

    private CacheUtils() {}

    public static String normalizeCloudPath(String path) {
        String p = path.trim();
        if (p.isEmpty()) return "/";
        p = p.replace("\\", "/");
        if (!p.startsWith("/")) p = "/" + p;
        while (p.contains("//")) p = p.replace("//", "/");
        if (p.length() > 1 && p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    public static String joinPath(String parentPath, String name) {
        String base = parentPath == null ? "/" : parentPath;
        if (base.isEmpty()) base = "/";
        String n = name != null ? name : "";
        n = n.replace("\\", "/");
        n = n.startsWith("/") ? n.substring(1) : n;
        if ("/".equals(base)) return "/" + n;
        return base + "/" + n;
    }

    public static String signatureFor(DirNode node) {
        StringBuilder sb = new StringBuilder();
        for (String cid : node.childDirIds()) {
            sb.append("D:").append(cid).append(";");
        }
        for (FileNode f : node.files()) {
            sb.append("F:").append(f.fileId()).append(":").append(f.updatedAt()).append(":").append(f.size()).append(";");
        }
        return Integer.toHexString(sb.toString().hashCode());
    }

    public static Set<String> newDirtySet() {
        return Collections.newSetFromMap(new ConcurrentHashMap<>());
    }

    public static Set<String> newTrackedSet() {
        return Collections.newSetFromMap(new ConcurrentHashMap<>());
    }

    public static String extractFileType(String fileName) {
        if (fileName == null) return "";
        int idx = fileName.lastIndexOf('.');
        if (idx >= 0 && idx < fileName.length() - 1) {
            return fileName.substring(idx + 1).toLowerCase(Locale.ROOT);
        }
        return "";
    }
}
