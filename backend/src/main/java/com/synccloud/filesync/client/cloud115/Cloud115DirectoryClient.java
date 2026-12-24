package com.synccloud.filesync.client.cloud115;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 115网盘目录操作客户端
 * 负责目录创建、移动、重命名、删除、回收站
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Cloud115DirectoryClient {

    private final Cloud115BaseClient baseClient;
    private final Cloud115FileClient fileClient;

    /**
     * 创建目录
     */
    public String createDirectory(String parentId, String name) throws Exception {
        return createDirectory(parentId, name, null);
    }

    /** 指定账号创建目录：multi-account 备份必须在目标账号下建目录，避免写到激活账号。 */
    public String createDirectory(String parentId, String name, String targetAccountId) throws Exception {
        Map<String, String> data = new HashMap<>();
        data.put("pid", parentId != null ? parentId : "0");
        data.put("file_name", name);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/folder/add", null, data, false, targetAccountId);

        if (response != null && response.has("data")) {
            JsonNode dataNode = response.get("data");
            if (dataNode.has("file_id")) {
                String fileId = dataNode.get("file_id").asText();
                log.info("创建目录成功: {} -> {}", name, fileId);
                return fileId;
            }
            if (dataNode.has("cid")) {
                String cid = dataNode.get("cid").asText();
                log.info("创建目录成功: {} -> {}", name, cid);
                return cid;
            }
        }

        log.error("创建目录失败: {}", response);
        return null;
    }

    /**
     * 重命名文件
     */
    public boolean renameFile(String fileId, String newName) throws Exception {
        Map<String, String> data = new HashMap<>();
        data.put("file_id", fileId);
        data.put("file_name", newName);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/ufile/update", null, data);

        if (response != null && response.has("state") && response.get("state").asBoolean()) {
            return true;
        }

        log.error("重命名失败: {}", response);
        return false;
    }

    /**
     * 移动文件
     */
    public boolean moveFiles(List<String> fileIds, String toCid) throws Exception {
        if (fileIds == null || fileIds.isEmpty()) {
            return true;
        }

        Map<String, String> data = new HashMap<>();
        data.put("file_ids", String.join(",", fileIds));
        data.put("to_cid", toCid);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/ufile/move", null, data);

        if (response != null && response.has("state") && response.get("state").asBoolean()) {
            return true;
        }

        log.error("移动文件失败: {}", response);
        return false;
    }

    /**
     * 复制文件
     */
    public boolean copyFiles(List<String> fileIds, String pid) throws Exception {
        if (fileIds == null || fileIds.isEmpty()) {
            return true;
        }

        Map<String, String> data = new HashMap<>();
        data.put("file_id", String.join(",", fileIds));
        data.put("pid", pid);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/ufile/copy", null, data);

        if (response != null && response.has("state") && response.get("state").asBoolean()) {
            return true;
        }

        log.error("复制文件失败: {}", response);
        return false;
    }

    /**
     * 删除文件
     */
    public boolean deleteFiles(List<String> fileIds) throws Exception {
        return deleteFiles(fileIds, null);
    }

    public boolean deleteFiles(List<String> fileIds, String targetAccountId) throws Exception {
        if (fileIds == null || fileIds.isEmpty()) {
            return true;
        }

        log.info("删除 {} 个文件, accountId: {}", fileIds.size(), targetAccountId);

        Map<String, String> data = new HashMap<>();
        data.put("file_ids", String.join(",", fileIds));

        JsonNode response = baseClient.makeApiRequest("POST", "/open/ufile/delete", null, data, false, targetAccountId);

        if (response != null && response.has("state") && response.get("state").asBoolean()) {
            log.info("成功删除 {} 个文件", fileIds.size());
            return true;
        }

        log.error("删除文件失败: {}", response);
        return false;
    }

    /**
     * 获取指定目录下的子目录列表（仅返回文件夹）
     */
    public List<Map<String, Object>> getDirectoryList(String parentId) throws Exception {
        log.info("获取目录列表, 父目录ID: {}", parentId);

        List<Map<String, Object>> directories = new ArrayList<>();
        int offset = 0;
        int limit = 100;

        while (true) {
            List<Map<String, Object>> files = fileClient.getFileList(parentId != null ? parentId : "0", limit, offset, null);

            if (files.isEmpty()) {
                break;
            }

            // 只添加文件夹（fc=0表示文件夹）
            for (Map<String, Object> item : files) {
                if ("0".equals(item.get("fc"))) {
                    directories.add(item);
                }
            }

            if (files.size() < limit) {
                break;
            }

            offset += limit;
        }

        log.info("目录 {} 下找到 {} 个子目录", parentId, directories.size());
        return directories;
    }

    public List<Map<String, Object>> getDirectoryList(String parentId, String targetAccountId) throws Exception {
        log.info("获取目录列表, 父目录ID: {}, accountId: {}", parentId, targetAccountId);

        List<Map<String, Object>> directories = new ArrayList<>();
        int offset = 0;
        int limit = 100;

        while (true) {
            List<Map<String, Object>> files = fileClient.getFileList(parentId != null ? parentId : "0", limit, offset, null, null, targetAccountId);

            if (files.isEmpty()) {
                break;
            }

            for (Map<String, Object> item : files) {
                if ("0".equals(item.get("fc"))) {
                    directories.add(item);
                }
            }

            if (files.size() < limit) {
                break;
            }

            offset += limit;
        }

        log.info("目录 {} 下找到 {} 个子目录", parentId, directories.size());
        return directories;
    }

    /**
     * 获取指定目录下的子目录列表（getDirectoryList的别名）
     */
    public List<Map<String, Object>> getDirectories(String parentId) throws Exception {
        return getDirectoryList(parentId);
    }

    public List<Map<String, Object>> getDirectories(String parentId, String targetAccountId) throws Exception {
        return getDirectoryList(parentId, targetAccountId);
    }

    /**
     * 获取文件夹的pick_code
     */
    public String getDirectoryPickCode(String directoryId) throws Exception {
        Map<String, Object> info = fileClient.getFileInfo(directoryId);
        if (info != null && info.get("pick_code") != null) {
            return (String) info.get("pick_code");
        }
        return null;
    }

    // ===================== Recycle Bin API =====================

    /**
     * List recycle bin items
     */
    public JsonNode listRecycleBin(int limit, int offset) throws Exception {
        return listRecycleBin(limit, offset, null);
    }

    public JsonNode listRecycleBin(int limit, int offset, String targetAccountId) throws Exception {
        Map<String, String> params = new HashMap<>();
        params.put("limit", String.valueOf(limit));
        params.put("offset", String.valueOf(offset));
        return baseClient.makeApiRequest("GET", "/open/rb/list", params, null, false, targetAccountId);
    }

    /**
     * Revert recycle bin items
     */
    public JsonNode revertRecycleBin(List<String> tids) throws Exception {
        return revertRecycleBin(tids, null);
    }

    public JsonNode revertRecycleBin(List<String> tids, String targetAccountId) throws Exception {
        if (tids == null || tids.isEmpty()) {
            throw new IllegalArgumentException("tids must not be empty");
        }
        Map<String, String> data = new HashMap<>();
        data.put("tid", String.join(",", tids));
        return baseClient.makeApiRequest("POST", "/open/rb/revert", null, data, false, targetAccountId);
    }

    /**
     * Delete recycle bin items (pass empty list to clear all)
     */
    public JsonNode deleteRecycleBin(List<String> tids) throws Exception {
        return deleteRecycleBin(tids, null);
    }

    public JsonNode deleteRecycleBin(List<String> tids, String targetAccountId) throws Exception {
        Map<String, String> data = new HashMap<>();
        if (tids != null && !tids.isEmpty()) {
            data.put("tid", String.join(",", tids));
        }
        return baseClient.makeApiRequest("POST", "/open/rb/del", null, data, false, targetAccountId);
    }
}
