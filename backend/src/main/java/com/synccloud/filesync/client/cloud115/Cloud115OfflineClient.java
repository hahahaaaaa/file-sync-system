package com.synccloud.filesync.client.cloud115;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/**
 * 115网盘离线任务客户端
 * 负责云下载任务、配额查询
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Cloud115OfflineClient {

    private final Cloud115BaseClient baseClient;

    /**
     * 获取云下载配额信息
     */
    public JsonNode getOfflineQuotaInfo() throws Exception {
        return baseClient.makeApiRequest("GET", "/open/offline/get_quota_info", null, null);
    }

    /**
     * 添加云下载链接任务
     */
    public JsonNode addOfflineTaskUrls(String urls, String wpPathId) throws Exception {
        Map<String, String> data = new HashMap<>();
        data.put("urls", urls);
        if (wpPathId != null && !wpPathId.isEmpty()) {
            data.put("wp_path_id", wpPathId);
        }
        return baseClient.makeApiRequest("POST", "/open/offline/add_task_urls", null, data);
    }

    /**
     * 添加云下载BT任务
     */
    public JsonNode addOfflineTaskBt(String infoHash, String wanted, String savePath, String torrentSha1, String pickCode, String wpPathId) throws Exception {
        Map<String, String> data = new HashMap<>();
        data.put("info_hash", infoHash);
        data.put("wanted", wanted);
        if (savePath != null && !savePath.isEmpty()) {
            data.put("save_path", savePath);
        }
        data.put("torrent_sha1", torrentSha1);
        data.put("pick_code", pickCode);
        if (wpPathId != null && !wpPathId.isEmpty()) {
            data.put("wp_path_id", wpPathId);
        }
        return baseClient.makeApiRequest("POST", "/open/offline/add_task_bt", null, data);
    }

    /**
     * 获取用户云下载任务列表
     */
    public JsonNode getOfflineTaskList(int page) throws Exception {
        Map<String, String> params = new HashMap<>();
        params.put("page", String.valueOf(page));
        return baseClient.makeApiRequest("GET", "/open/offline/get_task_list", params, null);
    }

    /**
     * 删除用户云下载任务
     */
    public JsonNode deleteOfflineTask(String infoHash, int delSourceFile) throws Exception {
        Map<String, String> data = new HashMap<>();
        data.put("info_hash", infoHash);
        data.put("del_source_file", String.valueOf(delSourceFile));
        return baseClient.makeApiRequest("POST", "/open/offline/del_task", null, data);
    }

    /**
     * 清空云下载任务
     */
    public JsonNode clearOfflineTasks(int flag) throws Exception {
        Map<String, String> data = new HashMap<>();
        data.put("flag", String.valueOf(flag));
        return baseClient.makeApiRequest("POST", "/open/offline/clear_task", null, data);
    }

    /**
     * 解析BT种子
     */
    public JsonNode parseTorrent(String torrentSha1, String pickCode) throws Exception {
        Map<String, String> data = new HashMap<>();
        data.put("torrent_sha1", torrentSha1);
        data.put("pick_code", pickCode);
        return baseClient.makeApiRequest("POST", "/open/offline/torrent", null, data);
    }
}
