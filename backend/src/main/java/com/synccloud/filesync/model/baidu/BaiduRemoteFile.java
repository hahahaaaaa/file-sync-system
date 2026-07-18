package com.synccloud.filesync.model.baidu;

/**
 * 百度网盘远程文件
 */
public class BaiduRemoteFile {
    private final String fsId;
    private final String path;
    private final String fileName;
    private final long size;
    private final long mtime;

    public BaiduRemoteFile(String fsId, String path, String fileName, long size, long mtime) {
        this.fsId = fsId;
        this.path = path;
        this.fileName = fileName;
        this.size = size;
        this.mtime = mtime;
    }

    public String getFsId() {
        return fsId;
    }

    public String getPath() {
        return path;
    }

    public String getFileName() {
        return fileName;
    }

    public long getSize() {
        return size;
    }

    public long getMtime() {
        return mtime;
    }
}
