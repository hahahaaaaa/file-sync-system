package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class EmbyClient {
    private final ObjectMapper objectMapper;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    public boolean testConnection(String serverUrl, String apiKey) {
        try {
            HttpResponse<String> res = send(serverUrl, "/System/Info/Public", apiKey, "GET", null, Duration.ofSeconds(15));
            if (res.statusCode() != 200) return false;
            JsonNode node = objectMapper.readTree(res.body());
            return node != null && node.has("Version");
        } catch (Exception e) {
            return false;
        }
    }

    public void refreshLibrary(String serverUrl, String apiKey) throws Exception {
        HttpResponse<String> res = send(serverUrl, "/Library/Refresh", apiKey, "POST", null, Duration.ofSeconds(30));
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("Emby刷新失败: HTTP " + res.statusCode());
        }
    }

    public List<JsonNode> listUsers(String serverUrl, String apiKey) throws Exception {
        HttpResponse<String> res = send(serverUrl, "/Users", apiKey, "GET", null, Duration.ofSeconds(30));
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("获取用户失败: HTTP " + res.statusCode());
        }
        JsonNode node = objectMapper.readTree(res.body());
        List<JsonNode> out = new ArrayList<>();
        if (node != null && node.isArray()) {
            node.forEach(out::add);
        }
        return out;
    }

    public List<JsonNode> listViews(String serverUrl, String apiKey, String userId) throws Exception {
        HttpResponse<String> res = send(serverUrl, "/Users/" + encodePath(userId) + "/Views", apiKey, "GET", null, Duration.ofSeconds(30));
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("获取媒体库失败: HTTP " + res.statusCode());
        }
        JsonNode node = objectMapper.readTree(res.body());
        List<JsonNode> out = new ArrayList<>();
        if (node != null && node.has("Items") && node.get("Items").isArray()) {
            node.get("Items").forEach(out::add);
        }
        return out;
    }

    public JsonNode listItems(String serverUrl,
                              String apiKey,
                              String userId,
                              String includeItemTypes,
                              boolean recursive,
                              String parentId,
                              int startIndex,
                              int limit,
                              String fields) throws Exception {
        StringBuilder path = new StringBuilder();
        path.append("/Users/").append(encodePath(userId)).append("/Items");
        path.append("?Recursive=").append(recursive ? "true" : "false");
        if (includeItemTypes != null && !includeItemTypes.isBlank()) {
            path.append("&IncludeItemTypes=").append(encode(includeItemTypes));
        }
        if (fields != null && !fields.isBlank()) {
            path.append("&Fields=").append(encode(fields));
        }
        if (parentId != null && !parentId.isBlank()) {
            path.append("&ParentId=").append(encode(parentId));
        }
        path.append("&StartIndex=").append(Math.max(0, startIndex));
        path.append("&Limit=").append(Math.max(1, Math.min(1000, limit)));

        HttpResponse<String> res = send(serverUrl, path.toString(), apiKey, "GET", null, Duration.ofSeconds(60));
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("获取Items失败: HTTP " + res.statusCode());
        }
        return objectMapper.readTree(res.body());
    }

    public void refreshItem(String serverUrl, String apiKey, String itemId, boolean recursive) throws Exception {
        String path = "/Items/" + encodePath(itemId) + "/Refresh?Recursive=" + (recursive ? "true" : "false");
        HttpResponse<String> res = send(serverUrl, path, apiKey, "POST", null, Duration.ofSeconds(60));
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("刷新失败: HTTP " + res.statusCode() + " (path=" + path + ", itemId=" + itemId + ")");
        }
    }

    public void deleteItem(String serverUrl, String apiKey, String itemId) throws Exception {
        String path = "/Items/" + encodePath(itemId);
        HttpResponse<String> res = send(serverUrl, path, apiKey, "DELETE", null, Duration.ofSeconds(60));
        if (res.statusCode() == 404) {
            return;
        }
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("删除失败: HTTP " + res.statusCode());
        }
    }

    public JsonNode getItem(String serverUrl, String apiKey, String itemId, String fields) throws Exception {
        return getItem(serverUrl, apiKey, null, itemId, fields);
    }

    public JsonNode getItemDetails(String serverUrl, String apiKey, String itemId) throws Exception {
        String fields = "MediaSources,Path,Name";
        String path = "/Items/" + encodePath(itemId) + "?Fields=" + encode(fields);
        HttpResponse<String> res = send(serverUrl, path, apiKey, "GET", null, Duration.ofSeconds(60));

        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("获取Item详情失败: HTTP " + res.statusCode() + " (path=" + path + ", itemId=" + itemId + ")");
        }
        return objectMapper.readTree(res.body());
    }

    public JsonNode getItem(String serverUrl, String apiKey, String userId, String itemId, String fields) throws Exception {
        // 如果提供了 userId，直接使用用户视角路径，避免先尝试通用路径可能导致的 404
        if (userId != null && !userId.isBlank()) {
            String userPath = "/Users/" + encodePath(userId) + "/Items/" + encodePath(itemId);
            if (fields != null && !fields.isBlank()) {
                userPath = userPath + "?Fields=" + encode(fields);
            }
            HttpResponse<String> res = send(serverUrl, userPath, apiKey, "GET", null, Duration.ofSeconds(60));
            if (res.statusCode() >= 200 && res.statusCode() < 300) {
                return objectMapper.readTree(res.body());
            }
            // 如果用户视角失败（例如404），再尝试通用路径作为兜底（虽然通常用户视角看不到的通用视角也看不到，或者无权访问）
            if (res.statusCode() != 404) {
                throw new RuntimeException("获取Item失败: HTTP " + res.statusCode() + " (path=" + userPath + ", itemId=" + itemId + ", userId=" + userId + ")");
            }
        }

        String path = "/Items/" + encodePath(itemId);
        if (fields != null && !fields.isBlank()) {
            path = path + "?Fields=" + encode(fields);
        }
        HttpResponse<String> res = send(serverUrl, path, apiKey, "GET", null, Duration.ofSeconds(60));
        
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("获取Item失败: HTTP " + res.statusCode() + " (path=" + path + ", itemId=" + itemId + ")");
        }
        return objectMapper.readTree(res.body());
    }

    public JsonNode getItemWithMetadata(String serverUrl, String apiKey, String itemId, String userId) throws Exception {
        String path = "/Items/" + encodePath(itemId);
        path += "?Fields=" + encode("Overview,BackdropImageTags,ImageTags,Studios,Genres,Taglines,PremiereDate,ProductionYear");
        if (userId != null && !userId.isBlank()) {
            path = "/Users/" + encodePath(userId) + "/Items/" + encodePath(itemId) 
                 + "?Fields=" + encode("Overview,BackdropImageTags,ImageTags,Studios,Genres,Taglines,PremiereDate,ProductionYear");
        }
        HttpResponse<String> res = send(serverUrl, path, apiKey, "GET", null, Duration.ofSeconds(60));
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("获取Item元数据失败: HTTP " + res.statusCode());
        }
        return objectMapper.readTree(res.body());
    }

    public List<JsonNode> remoteSearch(String serverUrl, String apiKey, String type, String searchTerm, String itemId) throws Exception {
        String t = type == null ? "" : type.trim();
        if (t.isEmpty()) {
            throw new IllegalArgumentException("type不能为空");
        }
        String endpoint = "/Items/RemoteSearch/" + t;
        String term = searchTerm == null ? "" : searchTerm;
        String id = itemId == null ? "" : itemId;

        String bodyWithItem = buildRemoteSearchBodySearchInfo(term, id);
        HttpResponse<String> res = send(serverUrl, endpoint, apiKey, "POST", bodyWithItem, Duration.ofSeconds(60));
        if (res.statusCode() >= 200 && res.statusCode() < 300) {
            return parseRemoteSearchResults(res.body());
        }

        String resp1 = res.body();
        if (res.statusCode() == 500 && containsNullRef(resp1)) {
            log.warn("Emby远程搜索服务端疑似空引用异常: path={}, body={}, resp={}", endpoint, clipBody(bodyWithItem), clipBody(resp1));
        }

        String bodyNoItem = buildRemoteSearchBodySearchInfo(term, null);
        HttpResponse<String> res2 = send(serverUrl, endpoint, apiKey, "POST", bodyNoItem, Duration.ofSeconds(60));
        if (res2.statusCode() >= 200 && res2.statusCode() < 300) {
            return parseRemoteSearchResults(res2.body());
        }

        String resp2 = res2.body();
        if (res2.statusCode() == 500 && containsNullRef(resp2)) {
            String bodyLegacy = buildRemoteSearchBodyLegacy(term, null);
            HttpResponse<String> res3 = send(serverUrl, endpoint, apiKey, "POST", bodyLegacy, Duration.ofSeconds(60));
            if (res3.statusCode() >= 200 && res3.statusCode() < 300) {
                return parseRemoteSearchResults(res3.body());
            }
            throw new RuntimeException("远程搜索失败: Emby服务端远程刮削组件异常（空引用）。请检查/禁用有问题的元数据插件或查看Emby日志。"
                    + " (path=" + endpoint
                    + ", body=" + clipBody(bodyNoItem)
                    + ", resp=" + clipBody(resp2)
                    + ", fallback=omitItemId)");
        }

        throw new RuntimeException("远程搜索失败: HTTP " + res2.statusCode()
                + " (path=" + endpoint
                + ", body=" + clipBody(bodyNoItem)
                + ", resp=" + clipBody(resp2)
                + ", fallback=omitItemId)");
    }

    private String buildRemoteSearchBodySearchInfo(String searchTerm, String itemIdOrNull) throws Exception {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        Map<String, Object> searchInfo = new java.util.LinkedHashMap<>();
        searchInfo.put("Name", searchTerm == null ? "" : searchTerm);
        payload.put("SearchInfo", searchInfo);
        if (itemIdOrNull != null && !itemIdOrNull.isBlank()) {
            payload.put("ItemId", itemIdOrNull);
        }
        payload.put("SearchProviderName", "");
        payload.put("IncludeDisabledProviders", Boolean.TRUE);
        return objectMapper.writeValueAsString(payload);
    }

    private String buildRemoteSearchBodyLegacy(String searchTerm, String itemIdOrNull) throws Exception {
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("SearchTerm", searchTerm == null ? "" : searchTerm);
        if (itemIdOrNull != null && !itemIdOrNull.isBlank()) {
            payload.put("ItemId", itemIdOrNull);
        }
        return objectMapper.writeValueAsString(payload);
    }

    private List<JsonNode> parseRemoteSearchResults(String body) throws Exception {
        JsonNode node = objectMapper.readTree(body);
        List<JsonNode> out = new ArrayList<>();
        if (node == null) return out;
        if (node.isArray()) {
            node.forEach(out::add);
        } else if (node.has("Items") && node.get("Items").isArray()) {
            node.get("Items").forEach(out::add);
        }
        return out;
    }

    private boolean containsNullRef(String resp) {
        if (resp == null) return false;
        return resp.contains("Object reference not set to an instance of an object");
    }

    public void applyRemoteSearch(String serverUrl, String apiKey, String itemId, JsonNode searchResult) throws Exception {
        if (searchResult == null) {
            throw new IllegalArgumentException("searchResult不能为空");
        }
        String endpoint = "/Items/RemoteSearch/Apply/" + encodePath(itemId);
        String body = objectMapper.writeValueAsString(searchResult);
        HttpResponse<String> res = send(serverUrl, endpoint, apiKey, "POST", body, Duration.ofSeconds(60));
        if (res.statusCode() < 200 || res.statusCode() >= 300) {
            throw new RuntimeException("应用刮削结果失败: HTTP " + res.statusCode() + " (path=" + endpoint + ", itemId=" + itemId + ")");
        }
    }

    public void markItemAsUnwatched(String serverUrl, String apiKey, String userId, String itemId) throws Exception {
        String path = "/Users/" + encodePath(userId) + "/PlayedItems/" + encodePath(itemId);
        HttpResponse<String> res = send(serverUrl, path, apiKey, "DELETE", null, Duration.ofSeconds(30));
        if (res.statusCode() >= 200 && res.statusCode() < 300) {
            log.info("已将Item标记为未观看: userId={}, itemId={}", userId, itemId);
        } else {
            log.warn("标记Item为未观看失败: HTTP {} (userId={}, itemId={})", res.statusCode(), userId, itemId);
        }
    }

    private HttpResponse<String> send(String serverUrl,
                                      String pathWithQuery,
                                      String apiKey,
                                      String method,
                                      String body,
                                      Duration timeout) throws Exception {
        String base = normalizeBaseUrl(serverUrl);
        List<String> bases = new ArrayList<>(2);
        bases.add(base);
        if (!base.endsWith("/emby")) {
            bases.add(base + "/emby");
        }
        for (String b : bases) {
            String url = b + pathWithQuery;
            url = appendApiKey(url, apiKey);
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(timeout == null ? Duration.ofSeconds(30) : timeout);
            builder.header("Accept", "application/json");
            builder.header("User-Agent", "file-sync-system");
            if ("POST".equalsIgnoreCase(method)) {
                if (body == null) {
                    builder.POST(HttpRequest.BodyPublishers.noBody());
                } else {
                    builder.header("Content-Type", "application/json");
                    builder.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
                }
            } else if ("DELETE".equalsIgnoreCase(method)) {
                builder.DELETE();
            } else {
                builder.GET();
            }
            HttpResponse<String> res = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 404 && bases.size() > 1 && b.equals(bases.get(0))) {
                continue;
            }
            return res;
        }
        throw new RuntimeException("Emby请求失败");
    }

    private String normalizeBaseUrl(String serverUrl) {
        if (serverUrl == null) return "";
        String s = serverUrl.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private String encode(String v) {
        try {
            return java.net.URLEncoder.encode(v, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            return v;
        }
    }

    private String encodePath(String v) {
        return encode(v).replace("+", "%20");
    }

    private String appendApiKey(String url, String apiKey) {
        if (apiKey == null || apiKey.isBlank()) return url;
        String encoded = encode(apiKey);
        if (url.contains("api_key=")) return url;
        return url + (url.contains("?") ? "&" : "?") + "api_key=" + encoded;
    }

    private String clipBody(String s) {
        if (s == null) return "";
        String v = s.replace("\r", "\\r").replace("\n", "\\n");
        int max = 800;
        if (v.length() <= max) return v;
        return v.substring(0, max) + "...";
    }
}
