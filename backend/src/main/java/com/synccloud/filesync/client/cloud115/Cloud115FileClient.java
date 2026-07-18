package com.synccloud.filesync.client.cloud115;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

/**
 * 115网盘文件查询客户端
 * 负责文件列表、搜索、信息查询
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Cloud115FileClient {

    private final Cloud115BaseClient baseClient;

    /**
     * 获取用户空间和VIP信息
     */
    public JsonNode getUserInfo() throws Exception {
        return baseClient.makeApiRequest("GET", "/open/user/info", null, null);
    }

    /**
     * 获取文件列表（支持分页，返回总数）
     */
    public Map<String, Object> getPagedFileList(String cid, int limit, int offset, String fileType, String suffix, String order, String asc) throws Exception {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("cid", cid != null ? cid : "0");
        params.put("limit", String.valueOf(limit));
        params.put("offset", String.valueOf(offset));

        if (fileType != null && !fileType.isEmpty()) {
            params.put("type", fileType);
            params.put("stdir", "0");
            params.put("show_dir", "0");
        } else {
            params.put("stdir", "1");
            params.put("show_dir", "1");
        }
        if (suffix != null && !suffix.isEmpty()) {
            params.put("suffix", suffix);
        }
        if (order != null && !order.isEmpty()) {
            params.put("o", order);
        }
        if (asc != null && !asc.isEmpty()) {
            params.put("asc", asc);
        }

        JsonNode response = baseClient.makeApiRequest("GET", "/open/ufile/files", params, null);

        List<Map<String, Object>> files = new ArrayList<>();
        int count = 0;

        if (response != null) {
            if (response.has("count")) {
                count = response.get("count").asInt();
            }

            if (response.has("data")) {
                JsonNode dataNode = response.get("data");
                if (dataNode.isArray()) {
                    for (JsonNode item : dataNode) {
                        Map<String, Object> file = new HashMap<>();
                        file.put("fid", item.has("fid") ? item.get("fid").asText() : null);
                        file.put("fn", item.has("fn") ? item.get("fn").asText() : null);
                        file.put("fs", item.has("fs") ? item.get("fs").asLong() : 0);
                        file.put("fc", item.has("fc") ? item.get("fc").asText() : "1");
                        file.put("cid", item.has("cid") ? item.get("cid").asText() : null);
                        file.put("pid", item.has("pid") ? item.get("pid").asText() : null);
                        if (item.has("pick_code")) {
                            file.put("pc", item.get("pick_code").asText());
                        } else if (item.has("pc")) {
                            file.put("pc", item.get("pc").asText());
                        } else {
                            file.put("pc", null);
                        }
                        file.put("sha1", item.has("sha1") ? item.get("sha1").asText() : null);
                        file.put("upt", item.has("upt") ? item.get("upt").asLong() : 0);
                        files.add(file);
                    }
                }
            }
        }

        // 如果没有返回count，尝试用当前列表大小兜底，并支持分页推断
        if (count == 0 && !files.isEmpty()) {
            count = offset + files.size();
            if (files.size() >= limit) {
                count += 1;
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("data", files);
        result.put("total", count);
        return result;
    }

    /**
     * 获取文件列表
     */
    public List<Map<String, Object>> getFileList(String cid, int limit, int offset, String fileType, String suffix) throws Exception {
        Map<String, Object> result = getPagedFileList(cid, limit, offset, fileType, suffix, null, null);
        return (List<Map<String, Object>>) result.get("data");
    }

    public List<Map<String, Object>> getFileList(String cid, int limit, int offset, String fileType) throws Exception {
        return getFileList(cid, limit, offset, fileType, null);
    }

    public List<Map<String, Object>> getFileList(String cid, int limit, int offset, String fileType, String suffix, String targetAccountId) throws Exception {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("cid", cid != null ? cid : "0");
        params.put("limit", String.valueOf(limit));
        params.put("offset", String.valueOf(offset));

        if (fileType != null && !fileType.isEmpty()) {
            params.put("type", fileType);
            params.put("stdir", "0");
            params.put("show_dir", "0");
        } else {
            params.put("stdir", "1");
            params.put("show_dir", "1");
        }
        if (suffix != null && !suffix.isEmpty()) {
            params.put("suffix", suffix);
        }

        JsonNode response = baseClient.makeApiRequest("GET", "/open/ufile/files", params, null, false, targetAccountId);

        if (response != null && response.has("data")) {
            List<Map<String, Object>> files = new ArrayList<>();
            JsonNode dataNode = response.get("data");
            if (dataNode.isArray()) {
                for (JsonNode item : dataNode) {
                    Map<String, Object> file = new HashMap<>();
                    file.put("fid", item.has("fid") ? item.get("fid").asText() : null);
                    file.put("fn", item.has("fn") ? item.get("fn").asText() : null);
                    file.put("fs", item.has("fs") ? item.get("fs").asLong() : 0);
                    file.put("fc", item.has("fc") ? item.get("fc").asText() : "1");
                    file.put("cid", item.has("cid") ? item.get("cid").asText() : null);
                    file.put("pid", item.has("pid") ? item.get("pid").asText() : null);
                    if (item.has("pick_code")) {
                        file.put("pc", item.get("pick_code").asText());
                    } else if (item.has("pc")) {
                        file.put("pc", item.get("pc").asText());
                    } else {
                        file.put("pc", null);
                    }
                    file.put("sha1", item.has("sha1") ? item.get("sha1").asText() : null);
                    file.put("upt", item.has("upt") ? item.get("upt").asLong() : 0);
                    files.add(file);
                }
            }
            return files;
        }

        return Collections.emptyList();
    }

    /**
     * 获取分类文件列表（支持排序，仅返回文件，不递归子目录）
     */
    public List<Map<String, Object>> getCategoryFileList(String cid, String fileType, String order, String asc, int limit, int offset, String targetAccountId) throws Exception {
        Map<String, Object> result = getPagedFileList(cid, limit, offset, fileType, null, order, asc);
        return (List<Map<String, Object>>) result.get("data");
    }

    /**
     * 获取所有视频文件
     */
    public List<Map<String, Object>> getAllVideos(int limit) throws Exception {
        log.info("获取所有视频文件（全局扫描）");

        List<Map<String, Object>> allVideos = new ArrayList<>();
        int offset = 0;

        while (true) {
            List<Map<String, Object>> videos = getFileList("0", limit, offset, "4");

            if (videos.isEmpty()) {
                break;
            }

            // 只添加文件（fc=1），不添加目录
            for (Map<String, Object> item : videos) {
                if ("1".equals(item.get("fc"))) {
                    allVideos.add(item);
                }
            }

            log.info("已扫描 {} 个视频...", allVideos.size());

            if (videos.size() < limit) {
                break;
            }

            offset += limit;
        }

        log.info("全部视频拉取完成: {} 个", allVideos.size());
        return allVideos;
    }

    /**
     * 获取指定目录下的视频文件
     */
    public List<Map<String, Object>> getVideosByDirectory(String directoryId, int limit) throws Exception {
        log.info("获取目录 {} 下的视频文件", directoryId);

        List<Map<String, Object>> videos = new ArrayList<>();
        int offset = 0;

        while (true) {
            List<Map<String, Object>> files = getFileList(directoryId, limit, offset, "4");

            if (files.isEmpty()) {
                break;
            }

            for (Map<String, Object> item : files) {
                if ("1".equals(item.get("fc"))) {
                    videos.add(item);
                }
            }

            if (files.size() < limit) {
                break;
            }

            offset += limit;
        }

        log.info("目录 {} 中找到 {} 个视频文件", directoryId, videos.size());
        return videos;
    }

    /**
     * 获取指定目录下的所有文件（不限类型）
     */
    public List<Map<String, Object>> getAllFilesByDirectory(String directoryId, int limit) throws Exception {
        return getAllFilesByDirectoryRecursive(directoryId, limit, "");
    }

    /**
     * 递归获取指定目录下的所有文件（包括子目录）- 多线程版本
     */
    public List<Map<String, Object>> getAllFilesByDirectoryRecursive(String directoryId, int limit, String relativePath) throws Exception {
        log.info("递归获取目录 {} 下的所有文件, 相对路径: {}", directoryId, relativePath);

        List<Map<String, Object>> allFiles = Collections.synchronizedList(new ArrayList<>());
        List<Map<String, Object>> subDirectories = new ArrayList<>();
        int offset = 0;

        // 第一步：获取当前目录的文件和子目录
        while (true) {
            List<Map<String, Object>> items = getFileList(directoryId, limit, offset, null);

            if (items.isEmpty()) {
                break;
            }

            for (Map<String, Object> item : items) {
                String fc = String.valueOf(item.get("fc"));
                if ("1".equals(fc)) {
                    item.put("relativePath", relativePath);
                    allFiles.add(item);
                } else if ("0".equals(fc)) {
                    subDirectories.add(item);
                }
            }

            if (items.size() < limit) {
                break;
            }

            offset += limit;
        }

        log.info("目录 {} 中找到 {} 个文件，{} 个子目录", directoryId, allFiles.size(), subDirectories.size());

        // 第二步：多线程并行扫描子目录
        if (!subDirectories.isEmpty()) {
            int threadCount = Math.min(subDirectories.size(), 5); // 最多5个线程并行扫描
            ExecutorService executor = Executors.newFixedThreadPool(threadCount);

            try {
                List<Future<List<Map<String, Object>>>> futures = new ArrayList<>();

                for (Map<String, Object> subDir : subDirectories) {
                    String subDirId = (String) subDir.get("fid");
                    String subDirName = (String) subDir.get("fn");
                    String newRelativePath = relativePath.isEmpty() ? subDirName : relativePath + "/" + subDirName;

                    futures.add(executor.submit(() -> {
                        try {
                            return getAllFilesByDirectoryRecursive(subDirId, limit, newRelativePath);
                        } catch (Exception e) {
                            log.error("扫描子目录失败: {}", subDirName, e);
                            return Collections.<Map<String, Object>>emptyList();
                        }
                    }));
                }

                // 收集所有子目录的结果
                for (Future<List<Map<String, Object>>> future : futures) {
                    try {
                        List<Map<String, Object>> subFiles = future.get(120, TimeUnit.SECONDS);
                        allFiles.addAll(subFiles);
                    } catch (Exception e) {
                        log.error("获取子目录结果失败", e);
                    }
                }
            } finally {
                executor.shutdown();
                try {
                    if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                        executor.shutdownNow();
                    }
                } catch (InterruptedException e) {
                    executor.shutdownNow();
                }
            }
        }

        return allFiles;
    }

    /**
     * 搜索文件
     */
    public Map<String, Object> searchFiles(String searchValue, int limit, int offset, String cid) throws Exception {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("search_value", searchValue);
        params.put("limit", String.valueOf(limit));
        params.put("offset", String.valueOf(offset));
        if (cid != null && !cid.isEmpty()) {
            params.put("cid", cid);
        }

        JsonNode response = baseClient.makeApiRequest("GET", "/open/ufile/search", params, null);

        Map<String, Object> result = new HashMap<>();
        List<Map<String, Object>> files = new ArrayList<>();

        if (response != null) {
            if (response.has("count")) {
                result.put("count", response.get("count").asInt());
            }

            if (response.has("data")) {
                JsonNode dataNode = response.get("data");
                if (dataNode.isArray()) {
                    for (JsonNode item : dataNode) {
                        Map<String, Object> file = new HashMap<>();
                        file.put("fid", item.has("file_id") ? item.get("file_id").asText() : null);
                        file.put("fn", item.has("file_name") ? item.get("file_name").asText() : null);
                        file.put("fs", item.has("file_size") ? item.get("file_size").asLong() : 0);
                        file.put("fc", item.has("file_category") ? item.get("file_category").asText() : "1");
                        file.put("pid", item.has("parent_id") ? item.get("parent_id").asText() : null);
                        file.put("pc", item.has("pick_code") ? item.get("pick_code").asText() : null);
                        file.put("sha1", item.has("sha1") ? item.get("sha1").asText() : null);
                        file.put("upt", item.has("user_ptime") ? item.get("user_ptime").asLong() : 0);
                        files.add(file);
                    }
                }
            }
        }

        result.put("data", files);
        return result;
    }

    /**
     * 获取文件/目录信息（包含pick_code）
     */
    public Map<String, Object> getFileInfo(String fileId) throws Exception {
        Map<String, String> params = new HashMap<>();
        params.put("file_id", fileId);

        JsonNode response = baseClient.makeApiRequest("GET", "/open/folder/get_info", params, null);

        if (response != null && response.has("data")) {
            JsonNode dataNode = response.get("data");
            Map<String, Object> info = new HashMap<>();
            info.put("file_id", dataNode.has("file_id") ? dataNode.get("file_id").asText() : fileId);
            info.put("file_name", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("name", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("fn", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("pick_code", dataNode.has("pick_code") ? dataNode.get("pick_code").asText() : null);
            info.put("sha1", dataNode.has("sha1") ? dataNode.get("sha1").asText() : null);
            info.put("file_category", dataNode.has("file_category") ? dataNode.get("file_category").asText() : null);
            info.put("size", dataNode.has("size") ? dataNode.get("size").asText() : null);
            info.put("size_byte", dataNode.has("size_byte") ? dataNode.get("size_byte").asLong() : 0L);
            info.put("paths", dataNode.has("paths") ? dataNode.get("paths") : null);
            return info;
        }

        return null;
    }

    public Map<String, Object> getFileInfo(String fileId, String targetAccountId) throws Exception {
        Map<String, String> params = new HashMap<>();
        params.put("file_id", fileId);

        JsonNode response = baseClient.makeApiRequest("GET", "/open/folder/get_info", params, null, false, targetAccountId);

        if (response != null && response.has("data")) {
            JsonNode dataNode = response.get("data");
            Map<String, Object> info = new HashMap<>();
            info.put("file_id", dataNode.has("file_id") ? dataNode.get("file_id").asText() : fileId);
            info.put("file_name", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("name", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("fn", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("pick_code", dataNode.has("pick_code") ? dataNode.get("pick_code").asText() : null);
            info.put("sha1", dataNode.has("sha1") ? dataNode.get("sha1").asText() : null);
            info.put("file_category", dataNode.has("file_category") ? dataNode.get("file_category").asText() : null);
            info.put("size", dataNode.has("size") ? dataNode.get("size").asText() : null);
            info.put("size_byte", dataNode.has("size_byte") ? dataNode.get("size_byte").asLong() : 0L);
            info.put("paths", dataNode.has("paths") ? dataNode.get("paths") : null);
            return info;
        }

        return null;
    }

    /**
     * 根据文件路径获取文件/目录信息（包含pick_code）
     */
    public Map<String, Object> getFileInfoByPath(String path) throws Exception {
        Map<String, String> data = new HashMap<>();
        data.put("path", path);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/folder/get_info", null, data);

        if (response != null && response.has("data")) {
            JsonNode dataNode = response.get("data");
            Map<String, Object> info = new HashMap<>();
            info.put("file_id", dataNode.has("file_id") ? dataNode.get("file_id").asText() : null);
            info.put("file_name", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("name", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("fn", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("pick_code", dataNode.has("pick_code") ? dataNode.get("pick_code").asText() : null);
            info.put("sha1", dataNode.has("sha1") ? dataNode.get("sha1").asText() : null);
            info.put("file_category", dataNode.has("file_category") ? dataNode.get("file_category").asText() : null);
            info.put("size", dataNode.has("size") ? dataNode.get("size").asText() : null);
            info.put("size_byte", dataNode.has("size_byte") ? dataNode.get("size_byte").asLong() : 0L);
            info.put("paths", dataNode.has("paths") ? dataNode.get("paths") : null);
            return info;
        }

        return null;
    }

    public Map<String, Object> getFileInfoByPath(String path, String targetAccountId) throws Exception {
        Map<String, String> data = new HashMap<>();
        data.put("path", path);

        JsonNode response = baseClient.makeApiRequest("POST", "/open/folder/get_info", null, data, false, targetAccountId);

        if (response != null && response.has("data")) {
            JsonNode dataNode = response.get("data");
            Map<String, Object> info = new HashMap<>();
            info.put("file_id", dataNode.has("file_id") ? dataNode.get("file_id").asText() : null);
            info.put("file_name", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("name", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("fn", dataNode.has("file_name") ? dataNode.get("file_name").asText() : null);
            info.put("pick_code", dataNode.has("pick_code") ? dataNode.get("pick_code").asText() : null);
            info.put("sha1", dataNode.has("sha1") ? dataNode.get("sha1").asText() : null);
            info.put("file_category", dataNode.has("file_category") ? dataNode.get("file_category").asText() : null);
            info.put("size", dataNode.has("size") ? dataNode.get("size").asText() : null);
            info.put("size_byte", dataNode.has("size_byte") ? dataNode.get("size_byte").asLong() : 0L);
            info.put("paths", dataNode.has("paths") ? dataNode.get("paths") : null);
            return info;
        }

        return null;
    }

    /**
     * 获取目录ID（按名称查找）
     */
    public String getDirectoryIdByName(String name, String parentId) throws Exception {
        return getDirectoryIdByName(name, parentId, null);
    }

    public String getDirectoryIdByName(String name, String parentId, String targetAccountId) throws Exception {
        List<Map<String, Object>> files = getFileList(parentId != null ? parentId : "0", 1150, 0, null, null, targetAccountId);

        for (Map<String, Object> item : files) {
            if ("0".equals(item.get("fc")) && name.equals(item.get("fn"))) {
                // 115 目录的 ID 字段是 cid，文件是 fid
                String dirId = (String) item.get("cid");
                if (dirId == null || dirId.isBlank()) {
                    dirId = (String) item.get("fid");
                }
                return dirId;
            }
        }

        return null;
    }
}
