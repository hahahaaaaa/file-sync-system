package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.synccloud.filesync.client.Cloud115ApiClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 115网盘回收站服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class Cloud115RecycleBinService implements RecycleBinService {

    private final Cloud115ApiClient apiClient;

    @Override
    public Map<String, Object> list(int limit, int offset, String accountId) throws Exception {
        int safeLimit = Math.min(Math.max(limit, 1), 200);
        JsonNode response = apiClient.listRecycleBin(safeLimit, offset, accountId);

        Map<String, Object> result = new LinkedHashMap<>();
        if (response == null || !response.path("state").asBoolean(false)) {
            String msg = response != null ? response.path("message").asText("获取回收站列表失败") : "获取回收站列表失败";
            log.warn("获取回收站列表失败: accountId={}, msg={}", accountId, msg);
            result.put("items", Collections.emptyList());
            result.put("total", 0);
            result.put("offset", offset);
            result.put("limit", safeLimit);
            return result;
        }

        JsonNode data = response.path("data");
        List<Map<String, Object>> items = new ArrayList<>();

        data.fields().forEachRemaining(entry -> {
            String key = entry.getKey();
            if (key.equals("offset") || key.equals("limit") || key.equals("count") || key.equals("rb_pass")) {
                return;
            }
            JsonNode fileNode = entry.getValue();
            if (fileNode.isObject()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", fileNode.path("id").asText(key));
                item.put("file_name", fileNode.path("file_name").asText(""));
                item.put("type", fileNode.path("type").asText("1"));
                item.put("file_size", fileNode.path("file_size").asText("0"));
                item.put("dtime", fileNode.path("dtime").asText(""));
                item.put("thumb_url", fileNode.path("thumb_url").asText(""));
                item.put("status", fileNode.path("status").asText("0"));
                item.put("cid", fileNode.path("cid").asLong(0));
                item.put("parent_name", fileNode.path("parent_name").asText(""));
                item.put("pick_code", fileNode.path("pick_code").asText(""));
                items.add(item);
            }
        });

        long total = 0;
        if (data.has("count")) {
            try {
                total = Long.parseLong(data.path("count").asText("0"));
            } catch (NumberFormatException e) {
                total = items.size();
            }
        } else {
            total = items.size();
        }

        result.put("items", items);
        result.put("total", total);
        result.put("offset", data.path("offset").asInt(offset));
        result.put("limit", data.path("limit").asInt(safeLimit));
        result.put("rb_pass", data.path("rb_pass").asInt(0));
        return result;
    }

    @Override
    public Map<String, Object> revert(List<String> tids, String accountId) throws Exception {
        if (tids == null || tids.isEmpty()) {
            throw new IllegalArgumentException("还原ID列表不能为空");
        }
        log.info("还原回收站文件: accountId={}, 数量={}, tids={}", accountId, tids.size(), tids);
        JsonNode response = apiClient.revertRecycleBin(tids, accountId);

        Map<String, Object> result = new LinkedHashMap<>();
        boolean overallState = response != null && response.path("state").asBoolean(false);
        result.put("state", overallState);
        result.put("message", response != null ? response.path("message").asText("") : "");

        Map<String, Object> details = new LinkedHashMap<>();
        if (response != null && response.has("data")) {
            response.path("data").fields().forEachRemaining(entry -> {
                JsonNode v = entry.getValue();
                Map<String, Object> itemResult = new LinkedHashMap<>();
                itemResult.put("state", v.path("state").asBoolean(false));
                itemResult.put("error", v.path("error").asText(""));
                itemResult.put("errno", v.path("errno").asInt(0));
                details.put(entry.getKey(), itemResult);
            });
        }
        result.put("details", details);
        if (overallState) {
            log.info("还原回收站文件成功: accountId={}, 数量={}", accountId, tids.size());
        } else {
            log.warn("还原回收站文件失败: accountId={}, message={}", accountId, result.get("message"));
        }
        return result;
    }

    @Override
    public boolean delete(List<String> tids, String accountId) throws Exception {
        boolean isDeleteAll = (tids == null || tids.isEmpty());
        if (isDeleteAll) {
            log.info("清空回收站: accountId={}", accountId);
        } else {
            log.info("删除回收站文件: accountId={}, 数量={}, tids={}", accountId, tids.size(), tids);
        }
        JsonNode response = apiClient.deleteRecycleBin(tids, accountId);
        boolean success = response != null && response.path("state").asBoolean(false);
        if (success) {
            if (isDeleteAll) {
                log.info("清空回收站成功: accountId={}", accountId);
            } else {
                log.info("删除回收站文件成功: accountId={}, 数量={}", accountId, tids.size());
            }
        } else {
            String msg = response != null ? response.path("message").asText("删除回收站文件失败") : "删除回收站文件失败";
            log.warn("删除回收站文件失败: accountId={}, msg={}", accountId, msg);
        }
        return success;
    }
}
