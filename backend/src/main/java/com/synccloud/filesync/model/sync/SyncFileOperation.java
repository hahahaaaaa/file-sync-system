package com.synccloud.filesync.model.sync;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.nio.file.Path;
import java.util.Map;

/**
 * 同步文件操作（上传/下载条目）
 */
public class SyncFileOperation {
    public String type;
    public String fileName;
    public String relativePath;  // 相对路径（包含子目录）
    @JsonIgnore
    public Path localPath;
    public Map<String, Object> cloudFile;
    public long fileSize;
    public volatile String downloadUrl;  // 下载地址

    public SyncFileOperation() {
    }

    public SyncFileOperation(String type, String fileName, String relativePath, Path localPath, Map<String, Object> cloudFile, long fileSize) {
        this.type = type;
        this.fileName = fileName;
        this.relativePath = relativePath;
        this.localPath = localPath;
        this.cloudFile = cloudFile;
        this.fileSize = fileSize;
    }

    @JsonProperty("localPath")
    public String getLocalPathValue() {
        return localPath != null ? localPath.toString() : null;
    }

    @JsonProperty("localPath")
    public void setLocalPathValue(String localPath) {
        this.localPath = localPath != null && !localPath.isBlank() ? Path.of(localPath) : null;
    }
}
