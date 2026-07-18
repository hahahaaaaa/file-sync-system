package com.synccloud.filesync.model.cache;

import java.util.HashMap;
import java.util.Map;

/**
 * 文件节点
 */
public class FileNode {
    private final String fileId;
    private final String fileName;
    private final String fileType;
    private final long size;
    private final long updatedAt;
    private final String parentPath;
    private final String fullPath;
    private final String sha1;
    private final String pickCode;

    public FileNode(String fileId, String fileName, String fileType, long size, long updatedAt,
                    String parentPath, String fullPath, String sha1, String pickCode) {
        this.fileId = fileId;
        this.fileName = fileName;
        this.fileType = fileType;
        this.size = size;
        this.updatedAt = updatedAt;
        this.parentPath = parentPath;
        this.fullPath = fullPath;
        this.sha1 = sha1;
        this.pickCode = pickCode;
    }

    public String fileId() { return fileId; }
    public String fileName() { return fileName; }
    public String fileType() { return fileType; }
    public long size() { return size; }
    public long updatedAt() { return updatedAt; }
    public String parentPath() { return parentPath; }
    public String fullPath() { return fullPath; }
    public String sha1() { return sha1; }
    public String pickCode() { return pickCode; }

    public FileNode withParentPath(String newParentPath) {
        String pp = newParentPath != null ? newParentPath : "/";
        String full = CacheUtils.joinPath(pp, fileName);
        return new FileNode(fileId, fileName, fileType, size, updatedAt, pp, full, sha1, pickCode);
    }

    public static FileNode fromApi(Map<String, Object> item, String parentPath) {
        String fid = (String) item.get("fid");
        String fn = (String) item.get("fn");
        long fs = item.get("fs") instanceof Number ? ((Number) item.get("fs")).longValue() : 0L;
        long upt = item.get("upt") instanceof Number ? ((Number) item.get("upt")).longValue() : 0L;
        String sha1 = item.get("sha1") != null ? String.valueOf(item.get("sha1")) : null;
        String pc = item.get("pc") != null ? String.valueOf(item.get("pc")) : null;
        String type = CacheUtils.extractFileType(fn);
        String pp = parentPath != null ? parentPath : "/";
        String full = CacheUtils.joinPath(pp, fn);
        return new FileNode(fid, fn, type, fs, upt, pp, full, sha1, pc);
    }

    public Map<String, Object> asMap() {
        Map<String, Object> m = new HashMap<>();
        m.put("fid", fileId);
        m.put("fn", fileName);
        m.put("fc", "1");
        m.put("fileType", fileType);
        m.put("fs", size);
        m.put("upt", updatedAt);
        m.put("updated", updatedAt);
        m.put("sha1", sha1);
        m.put("pc", pickCode);
        m.put("path", fullPath);
        return m;
    }
}
