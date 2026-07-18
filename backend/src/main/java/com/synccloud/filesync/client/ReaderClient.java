package com.synccloud.filesync.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;

/**
 * Reader 服务器版 API 客户端。
 * 基础路径：{readerBaseUrl}/reader3
 */
@Slf4j
public class ReaderClient {

    private final String baseUrl;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String authHeader;

    public ReaderClient(String readerBaseUrl, String apiPrefix, String authMode,
                         String username, String password, String customHeader,
                         ObjectMapper objectMapper) {
        this.baseUrl = readerBaseUrl.replaceAll("/+$", "") + apiPrefix;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        if ("BASIC".equalsIgnoreCase(authMode) && username != null && !username.isBlank()) {
            String credentials = username + ":" + (password != null ? password : "");
            this.authHeader = "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes());
        } else if ("HEADER".equalsIgnoreCase(authMode) && customHeader != null && !customHeader.isBlank()) {
            this.authHeader = customHeader;
        } else {
            this.authHeader = null;
        }
    }

    public record ReaderResponse(boolean isSuccess, String errorMsg, JsonNode data) {}

    public boolean testConnection() throws Exception {
        ReaderResponse resp = get("/getBookSources");
        return resp.isSuccess;
    }

    /**
     * 获取已导入的书源列表。
     */
    public JsonNode getBookSources() throws Exception {
        ReaderResponse resp = get("/getBookSources");
        if (!resp.isSuccess) {
            throw new RuntimeException("获取书源列表失败: " + resp.errorMsg);
        }
        return resp.data;
    }

    /**
     * 导入或更新书源。
     */
    public boolean saveBookSource(Map<String, Object> bookSource) throws Exception {
        ReaderResponse resp = post("/saveBookSource", bookSource);
        if (!resp.isSuccess) {
            log.warn("导入书源失败: {}", resp.errorMsg);
            return false;
        }
        return true;
    }

    /**
     * 通过多书源搜索书籍。
     * Reader 返回 {"isSuccess":true, "data":{"lastIndex":0,"list":[...]}}，
     * 提取 data.list 作为书籍数组返回；单个书源时 list 可能只有一条。
     */
    public JsonNode searchBookMulti(String keyword) throws Exception {
        String encoded = java.net.URLEncoder.encode(keyword, "UTF-8");
        ReaderResponse resp = get("/searchBookMulti?key=" + encoded);
        log.info("searchBookMulti response: isSuccess={}, data={}",
                resp.isSuccess, resp.data != null ? resp.data.toString().substring(0, Math.min(500, resp.data.toString().length())) : "null");
        if (!resp.isSuccess) {
            throw new RuntimeException("搜索书籍失败: " + resp.errorMsg);
        }
        if (resp.data == null) {
            log.warn("searchBookMulti 返回 data=null");
            return null;
        }
        // Reader 返回 {"lastIndex": 0, "list": [...]}，提取 list
        if (resp.data.has("list")) {
            JsonNode list = resp.data.get("list");
            log.info("searchBookMulti 从 data.list 提取到 {} 条结果", list.isArray() ? list.size() : 1);
            return list;
        }
        return resp.data;
    }

    /**
     * 通过指定书源搜索书籍。
     */
    public JsonNode searchBookBySource(String keyword, String bookSourceUrl) throws Exception {
        String encoded = java.net.URLEncoder.encode(keyword, "UTF-8");
        ReaderResponse resp = get("/searchBook?url=" + encoded + "&source=" + java.net.URLEncoder.encode(bookSourceUrl, "UTF-8"));
        log.info("searchBook response: isSuccess={}, data={}",
                resp.isSuccess, resp.data != null ? resp.data.toString().substring(0, Math.min(500, resp.data.toString().length())) : "null");
        if (resp.data == null) {
            // 回退到 searchBookMulti
            log.info("searchBook 无结果，回退到 searchBookMulti");
            return searchBookMulti(keyword);
        }
        return resp.data;
    }

    /**
     * 将书籍加入书架。
     */
    public boolean saveBook(Map<String, Object> book) throws Exception {
        ReaderResponse resp = post("/saveBook", book);
        if (!resp.isSuccess) {
            log.warn("加入书架失败: {}", resp.errorMsg);
            return false;
        }
        return true;
    }

    /**
     * 刷新章节目录。
     */
    public boolean getChapterList(String bookUrl, boolean refresh) throws Exception {
        Map<String, Object> body = Map.of("url", bookUrl, "refresh", refresh ? 1 : 0);
        ReaderResponse resp = post("/getChapterList", body);
        if (!resp.isSuccess) {
            log.warn("刷新目录失败: {}", resp.errorMsg);
            return false;
        }
        return true;
    }

    private ReaderResponse get(String path) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(30))
                .GET();
        if (authHeader != null) {
            builder.header("Authorization", authHeader);
        }
        HttpRequest request = builder.build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return new ReaderResponse(false, "HTTP " + response.statusCode(), null);
        }
        return parseResponse(response.body());
    }

    private ReaderResponse post(String path, Object body) throws Exception {
        String json = objectMapper.writeValueAsString(body);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json));
        if (authHeader != null) {
            builder.header("Authorization", authHeader);
        }
        HttpRequest request = builder.build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            return new ReaderResponse(false, "HTTP " + response.statusCode(), null);
        }
        return parseResponse(response.body());
    }

    private ReaderResponse parseResponse(String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            boolean isSuccess = root.has("isSuccess") && root.get("isSuccess").asBoolean();
            String errorMsg = root.has("errorMsg") && !root.get("errorMsg").isNull()
                    ? root.get("errorMsg").asText() : null;
            JsonNode data = root.get("data");
            return new ReaderResponse(isSuccess, errorMsg, data);
        } catch (Exception e) {
            log.warn("解析 Reader 响应失败: {}", e.getMessage());
            return new ReaderResponse(false, "解析响应失败: " + e.getMessage(), null);
        }
    }
}
