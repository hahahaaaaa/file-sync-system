package com.synccloud.filesync.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.cloud115.*;
import com.synccloud.filesync.dto.CloudFileDownloadUrlDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 115网盘API客户端（兼容门面）
 * 所有方法委托给拆分后的专用客户端，保持对现有调用方的完全兼容。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class Cloud115ApiClient {

    private final Cloud115BaseClient baseClient;
    private final Cloud115FileClient fileClient;
    private final Cloud115DirectoryClient directoryClient;
    private final Cloud115UploadClient uploadClient;
    private final Cloud115DownloadClient downloadClient;
    private final Cloud115OfflineClient offlineClient;

    // ===================== Offline =====================

    public JsonNode getOfflineQuotaInfo() throws Exception {
        return offlineClient.getOfflineQuotaInfo();
    }

    public JsonNode addOfflineTaskUrls(String urls, String wpPathId) throws Exception {
        return offlineClient.addOfflineTaskUrls(urls, wpPathId);
    }

    public JsonNode addOfflineTaskBt(String infoHash, String wanted, String savePath, String torrentSha1, String pickCode, String wpPathId) throws Exception {
        return offlineClient.addOfflineTaskBt(infoHash, wanted, savePath, torrentSha1, pickCode, wpPathId);
    }

    public JsonNode getOfflineTaskList(int page) throws Exception {
        return offlineClient.getOfflineTaskList(page);
    }

    public JsonNode deleteOfflineTask(String infoHash, int delSourceFile) throws Exception {
        return offlineClient.deleteOfflineTask(infoHash, delSourceFile);
    }

    public JsonNode clearOfflineTasks(int flag) throws Exception {
        return offlineClient.clearOfflineTasks(flag);
    }

    public JsonNode parseTorrent(String torrentSha1, String pickCode) throws Exception {
        return offlineClient.parseTorrent(torrentSha1, pickCode);
    }

    // ===================== File Query =====================

    public JsonNode getUserInfo() throws Exception {
        return fileClient.getUserInfo();
    }

    public Map<String, Object> getPagedFileList(String cid, int limit, int offset, String fileType, String suffix, String order, String asc) throws Exception {
        return fileClient.getPagedFileList(cid, limit, offset, fileType, suffix, order, asc);
    }

    public List<Map<String, Object>> getFileList(String cid, int limit, int offset, String fileType, String suffix) throws Exception {
        return fileClient.getFileList(cid, limit, offset, fileType, suffix);
    }

    public List<Map<String, Object>> getFileList(String cid, int limit, int offset, String fileType) throws Exception {
        return fileClient.getFileList(cid, limit, offset, fileType);
    }

    public List<Map<String, Object>> getFileList(String cid, int limit, int offset, String fileType, String suffix, String targetAccountId) throws Exception {
        return fileClient.getFileList(cid, limit, offset, fileType, suffix, targetAccountId);
    }

    public List<Map<String, Object>> getCategoryFileList(String cid, String fileType, String order, String asc, int limit, int offset, String targetAccountId) throws Exception {
        return fileClient.getCategoryFileList(cid, fileType, order, asc, limit, offset, targetAccountId);
    }

    public List<Map<String, Object>> getAllVideos(int limit) throws Exception {
        return fileClient.getAllVideos(limit);
    }

    public List<Map<String, Object>> getVideosByDirectory(String directoryId, int limit) throws Exception {
        return fileClient.getVideosByDirectory(directoryId, limit);
    }

    public List<Map<String, Object>> getAllFilesByDirectory(String directoryId, int limit) throws Exception {
        return fileClient.getAllFilesByDirectory(directoryId, limit);
    }

    public List<Map<String, Object>> getAllFilesByDirectoryRecursive(String directoryId, int limit, String relativePath) throws Exception {
        return fileClient.getAllFilesByDirectoryRecursive(directoryId, limit, relativePath);
    }

    public Map<String, Object> searchFiles(String searchValue, int limit, int offset, String cid) throws Exception {
        return fileClient.searchFiles(searchValue, limit, offset, cid);
    }

    public Map<String, Object> getFileInfo(String fileId) throws Exception {
        return fileClient.getFileInfo(fileId);
    }

    public Map<String, Object> getFileInfo(String fileId, String targetAccountId) throws Exception {
        return fileClient.getFileInfo(fileId, targetAccountId);
    }

    public Map<String, Object> getFileInfoByPath(String path) throws Exception {
        return fileClient.getFileInfoByPath(path);
    }

    public Map<String, Object> getFileInfoByPath(String path, String targetAccountId) throws Exception {
        return fileClient.getFileInfoByPath(path, targetAccountId);
    }

    public String getDirectoryIdByName(String name, String parentId) throws Exception {
        return fileClient.getDirectoryIdByName(name, parentId);
    }

    public String getDirectoryIdByName(String name, String parentId, String targetAccountId) throws Exception {
        return fileClient.getDirectoryIdByName(name, parentId, targetAccountId);
    }

    // ===================== Directory Operations =====================

    public String createDirectory(String parentId, String name) throws Exception {
        return directoryClient.createDirectory(parentId, name);
    }

    public String createDirectory(String parentId, String name, String targetAccountId) throws Exception {
        return directoryClient.createDirectory(parentId, name, targetAccountId);
    }

    public boolean renameFile(String fileId, String newName) throws Exception {
        return directoryClient.renameFile(fileId, newName);
    }

    public boolean moveFiles(List<String> fileIds, String toCid) throws Exception {
        return directoryClient.moveFiles(fileIds, toCid);
    }

    public boolean copyFiles(List<String> fileIds, String pid) throws Exception {
        return directoryClient.copyFiles(fileIds, pid);
    }

    public boolean deleteFiles(List<String> fileIds) throws Exception {
        return directoryClient.deleteFiles(fileIds);
    }

    public boolean deleteFiles(List<String> fileIds, String targetAccountId) throws Exception {
        return directoryClient.deleteFiles(fileIds, targetAccountId);
    }

    public List<Map<String, Object>> getDirectoryList(String parentId) throws Exception {
        return directoryClient.getDirectoryList(parentId);
    }

    public List<Map<String, Object>> getDirectoryList(String parentId, String targetAccountId) throws Exception {
        return directoryClient.getDirectoryList(parentId, targetAccountId);
    }

    public List<Map<String, Object>> getDirectories(String parentId) throws Exception {
        return directoryClient.getDirectories(parentId);
    }

    public List<Map<String, Object>> getDirectories(String parentId, String targetAccountId) throws Exception {
        return directoryClient.getDirectories(parentId, targetAccountId);
    }

    public String getDirectoryPickCode(String directoryId) throws Exception {
        return directoryClient.getDirectoryPickCode(directoryId);
    }

    // ===================== Recycle Bin =====================

    public JsonNode listRecycleBin(int limit, int offset) throws Exception {
        return directoryClient.listRecycleBin(limit, offset);
    }

    public JsonNode listRecycleBin(int limit, int offset, String targetAccountId) throws Exception {
        return directoryClient.listRecycleBin(limit, offset, targetAccountId);
    }

    public JsonNode revertRecycleBin(List<String> tids) throws Exception {
        return directoryClient.revertRecycleBin(tids);
    }

    public JsonNode revertRecycleBin(List<String> tids, String targetAccountId) throws Exception {
        return directoryClient.revertRecycleBin(tids, targetAccountId);
    }

    public JsonNode deleteRecycleBin(List<String> tids) throws Exception {
        return directoryClient.deleteRecycleBin(tids);
    }

    public JsonNode deleteRecycleBin(List<String> tids, String targetAccountId) throws Exception {
        return directoryClient.deleteRecycleBin(tids, targetAccountId);
    }

    // ===================== Download =====================

    public String getDownloadUrl(String pickCode) throws Exception {
        return downloadClient.getDownloadUrl(pickCode);
    }

    public CloudFileDownloadUrlDTO getDownloadUrlInfo(String pickCode) throws Exception {
        return downloadClient.getDownloadUrlInfo(pickCode);
    }

    public InputStream getDownloadStream(String pickCode) throws Exception {
        return downloadClient.getDownloadStream(pickCode);
    }

    public InputStream getDownloadStream(String pickCode, String targetAccountId) throws Exception {
        return downloadClient.getDownloadStream(pickCode, targetAccountId);
    }

    public InputStream getDownloadStream(String pickCode, Long startByte, Long endByte) throws Exception {
        return downloadClient.getDownloadStream(pickCode, startByte, endByte);
    }

    public boolean downloadFile(String pickCode, Path targetPath, Consumer<Long> progressCallback) throws Exception {
        return downloadClient.downloadFile(pickCode, targetPath, progressCallback);
    }

    public boolean downloadFileByUrl(String downloadUrl, Path targetPath, Consumer<Long> progressCallback) {
        return downloadClient.downloadFileByUrl(downloadUrl, targetPath, progressCallback);
    }

    public boolean downloadFolder(String directoryId, Path targetPath, Consumer<Long> progressCallback) throws Exception {
        return downloadClient.downloadFolder(directoryId, targetPath, progressCallback);
    }

    public boolean downloadFolderAndExtract(String directoryId, Path targetPath, Consumer<Long> progressCallback) throws Exception {
        return downloadClient.downloadFolderAndExtract(directoryId, targetPath, progressCallback);
    }

    public JsonNode getVideoPlay(String pickCode) throws Exception {
        return downloadClient.getVideoPlay(pickCode);
    }

    public JsonNode getVideoPlay(String pickCode, String targetAccountId) throws Exception {
        return downloadClient.getVideoPlay(pickCode, targetAccountId);
    }

    public JsonNode getVideoHistory(String pickCode) throws Exception {
        return downloadClient.getVideoHistory(pickCode);
    }

    public JsonNode saveVideoHistory(String pickCode, Long time, Boolean watchEnd) throws Exception {
        return downloadClient.saveVideoHistory(pickCode, time, watchEnd);
    }

    // ===================== Upload =====================

    public String uploadFile(Path filePath, String targetDirectoryId, Consumer<Long> progressCallback) throws Exception {
        return uploadClient.uploadFile(filePath, targetDirectoryId, progressCallback);
    }

    public String uploadFile(Path filePath, String targetDirectoryId, Consumer<Long> progressCallback, Long speedLimitKBps) throws Exception {
        return uploadClient.uploadFile(filePath, targetDirectoryId, progressCallback, speedLimitKBps);
    }

    public String uploadFile(Path filePath, String targetDirectoryId, Consumer<Long> progressCallback, Long speedLimitKBps, String resumePickCode) throws Exception {
        return uploadClient.uploadFile(filePath, targetDirectoryId, progressCallback, speedLimitKBps, resumePickCode);
    }

    /** 指定账号上传：备份等按账号隔离的链路使用，避免写到当前激活账号。 */
    public String uploadFile(Path filePath, String targetDirectoryId, Consumer<Long> progressCallback,
                             Long speedLimitKBps, String resumePickCode, String targetAccountId) throws Exception {
        return uploadClient.uploadFile(filePath, targetDirectoryId, progressCallback,
                speedLimitKBps, resumePickCode, targetAccountId);
    }

    public com.synccloud.filesync.dto.UploadResultDTO uploadFileWithDetails(
            Path filePath,
            String targetDirectoryId,
            Consumer<Long> progressCallback,
            Long speedLimitKBps,
            String resumePickCode) throws Exception {
        return uploadClient.uploadFileWithDetails(filePath, targetDirectoryId, progressCallback, speedLimitKBps, resumePickCode);
    }

    public JsonNode resumeUpload(long fileSize, String target, String fileid, String pickCode) throws Exception {
        return uploadClient.resumeUpload(fileSize, target, fileid, pickCode);
    }
}
