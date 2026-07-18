package com.synccloud.filesync.controller.baidupan;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.client.BaiduPanApiClient;
import com.synccloud.filesync.config.SyncProperties;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.entity.SyncHistory;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.SyncHistoryRepository;
import com.synccloud.filesync.service.BaiduPanUploadService;
import com.synccloud.filesync.service.LogStreamService;
import com.synccloud.filesync.service.OAuthService;
import com.synccloud.filesync.storage.StorageProvider;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;

/**
 * 百度网盘文件控制器（文件列表、基础操作）
 */
@Slf4j
@RestController
@RequestMapping("/baidu-pan/file")
@RequiredArgsConstructor
public class BaiduPanFileController {
    private static final long BAIDU_ACCOUNT_ID = -1L;

    private final BaiduPanApiClient apiClient;
    private final OAuthService oAuthService;
    private final SyncHistoryRepository historyRepository;
    private final ObjectMapper objectMapper;
    private final LogStreamService logStreamService;
    private final SyncProperties syncProperties;
    private final BaiduPanUploadService baiduPanUploadService;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(30))
            .build();

    @GetMapping("/list")
    public ApiResponse<Map<String, Object>> listFiles(
            @RequestParam(defaultValue = "0") String cid,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required = false) String order,
            @RequestParam(defaultValue = "0") int desc
    ) {
        try {
            String dir = normalizeDir(cid);
            Map<String, String> q = new LinkedHashMap<>();
            q.put("dir", dir);
            q.put("start", String.valueOf(offset));
            q.put("limit", String.valueOf(Math.min(Math.max(limit, 1), 1000)));
            if (order != null && !order.isBlank()) q.put("order", order);
            q.put("desc", String.valueOf(desc));
            q.put("web", "1");

            JsonNode json = apiClient.xpanFileGet("list", q);
            JsonNode listNode = json.has("list") ? json.get("list") : null;
            List<Map<String, Object>> fileList = new ArrayList<>();
            if (listNode != null && listNode.isArray()) {
                for (JsonNode it : listNode) {
                    Map<String, Object> item = adaptListItem(it);
                    fileList.add(item);
                }
            }
            
            Map<String, Object> result = new HashMap<>();
            result.put("data", fileList);
            // 百度API list接口通常不直接返回total，使用估算值支持前端分页
            // 如果当前页满了，假设至少还有1个文件，触发前端加载下一页
            int currentCount = fileList.size();
            int totalEstimate = offset + currentCount;
            if (currentCount >= Math.min(Math.max(limit, 1), 1000)) {
                totalEstimate += 1;
            }
            result.put("total", totalEstimate); 
            
            return ApiResponse.success(result);
        } catch (Exception e) {
            log.error("百度网盘获取文件列表失败", e);
            return ApiResponse.error("获取文件列表失败: " + e.getMessage());
        }
    }

    @GetMapping("/search")
    public ApiResponse<Map<String, Object>> search(
            @RequestParam String search_value,
            @RequestParam(defaultValue = "0") String cid
    ) {
        try {
            String dir = normalizeDir(cid);
            Map<String, String> q = new LinkedHashMap<>();
            q.put("key", search_value);
            q.put("dir", dir);
            q.put("recursion", "1");
            q.put("web", "1");

            JsonNode json = apiClient.xpanFileGet("search", q);
            JsonNode listNode = json.has("list") ? json.get("list") : null;
            List<Map<String, Object>> result = new ArrayList<>();
            if (listNode != null && listNode.isArray()) {
                for (JsonNode it : listNode) {
                    Map<String, Object> item = adaptListItem(it);
                    result.add(item);
                }
            }

            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.SEARCH)
                    .fileName(search_value)
                    .cloudPath(dir)
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .build());

            Map<String, Object> resp = new HashMap<>();
            resp.put("data", result);
            return ApiResponse.success(resp);
        } catch (Exception e) {
            log.error("百度网盘搜索失败", e);
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.SEARCH)
                    .fileName(search_value)
                    .cloudPath(cid)
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage(e.getMessage())
                    .build());
            return ApiResponse.error("搜索失败: " + e.getMessage());
        }
    }

    @GetMapping("/listall")
    public ApiResponse<JsonNode> listAll(
            @RequestParam(defaultValue = "/") String path,
            @RequestParam(defaultValue = "1") int recursion,
            @RequestParam(defaultValue = "0") int start,
            @RequestParam(defaultValue = "1000") int limit
    ) {
        try {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("path", path);
            q.put("recursion", String.valueOf(recursion));
            q.put("start", String.valueOf(start));
            q.put("limit", String.valueOf(Math.min(Math.max(limit, 1), 1000)));
            return ApiResponse.success(apiClient.xpanMultimediaGet("listall", q));
        } catch (Exception e) {
            return ApiResponse.error("获取递归文件列表失败: " + e.getMessage());
        }
    }

    @GetMapping("/doclist")
    public ApiResponse<JsonNode> docList(
            @RequestParam(defaultValue = "/") String parent_path,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer num,
            @RequestParam(required = false) String order,
            @RequestParam(required = false) Integer desc,
            @RequestParam(required = false) Integer recursion
    ) {
        try {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("parent_path", parent_path);
            if (page != null) q.put("page", String.valueOf(page));
            if (num != null) q.put("num", String.valueOf(num));
            if (order != null) q.put("order", order);
            if (desc != null) q.put("desc", String.valueOf(desc));
            if (recursion != null) q.put("recursion", String.valueOf(recursion));
            q.put("web", "0");
            return ApiResponse.success(apiClient.xpanFileGet("doclist", q));
        } catch (Exception e) {
            return ApiResponse.error("获取文档列表失败: " + e.getMessage());
        }
    }

    @GetMapping("/categoryinfo")
    public ApiResponse<JsonNode> categoryInfo(
            @RequestParam int category,
            @RequestParam(required = false) String parent_path,
            @RequestParam(required = false) Integer recursion
    ) {
        try {
            return ApiResponse.success(apiClient.categoryInfo(category, parent_path, recursion));
        } catch (Exception e) {
            return ApiResponse.error("获取分类文件总数失败: " + e.getMessage());
        }
    }

    @GetMapping("/categorylist")
    public ApiResponse<Map<String, Object>> categoryList(
            @RequestParam String category,
            @RequestParam(required = false) String parent_path,
            @RequestParam(required = false) Integer recursion,
            @RequestParam(required = false) String ext,
            @RequestParam(required = false) Integer start,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String order,
            @RequestParam(required = false) Integer desc
    ) {
        try {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("category", category);
            if (parent_path != null) q.put("parent_path", parent_path);
            if (recursion != null) q.put("recursion", String.valueOf(recursion));
            if (ext != null) q.put("ext", ext);
            if (start != null) q.put("start", String.valueOf(start));
            if (limit != null) q.put("limit", String.valueOf(limit));
            if (order != null) q.put("order", order);
            if (desc != null) q.put("desc", String.valueOf(desc));
            JsonNode json = apiClient.xpanMultimediaGet("categorylist", q);
            JsonNode listNode = json.has("list") ? json.get("list") : null;
            List<Map<String, Object>> fileList = new ArrayList<>();
            if (listNode != null && listNode.isArray()) {
                for (JsonNode it : listNode) {
                    Map<String, Object> item = adaptListItem(it);
                    fileList.add(item);
                }
            }

            int startVal = start != null ? start : 0;
            int currentCount = fileList.size();
            int totalEstimate = startVal + currentCount;
            if (json.has("has_more") && json.get("has_more").asInt() == 1) {
                totalEstimate += 1;
            }

            Map<String, Object> result = new HashMap<>();
            result.put("data", fileList);
            result.put("total", totalEstimate);
            return ApiResponse.success(result);
        } catch (Exception e) {
            return ApiResponse.error("获取分类文件列表失败: " + e.getMessage());
        }
    }

    @GetMapping("/metas")
    public ApiResponse<JsonNode> fileMetas(
            @RequestParam String fsids,
            @RequestParam(required = false) Integer dlink,
            @RequestParam(required = false) Integer thumb,
            @RequestParam(required = false) Integer extra,
            @RequestParam(required = false) Integer needmedia,
            @RequestParam(required = false) Integer detail
    ) {
        try {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("fsids", fsids);
            if (dlink != null) q.put("dlink", String.valueOf(dlink));
            if (thumb != null) q.put("thumb", String.valueOf(thumb));
            if (extra != null) q.put("extra", String.valueOf(extra));
            if (needmedia != null) q.put("needmedia", String.valueOf(needmedia));
            if (detail != null) q.put("detail", String.valueOf(detail));
            return ApiResponse.success(apiClient.xpanMultimediaGet("filemetas", q));
        } catch (Exception e) {
            return ApiResponse.error("获取文件信息失败: " + e.getMessage());
        }
    }

    @PostMapping("/rename")
    public ApiResponse<Boolean> rename(@RequestBody Map<String, Object> request) {
        String fileId = String.valueOf(request.getOrDefault("file_id", ""));
        String newName = String.valueOf(request.getOrDefault("file_name", ""));
        String parent = String.valueOf(request.getOrDefault("parent_cid", "0"));
        if (fileId.isBlank() || newName.isBlank()) {
            return ApiResponse.error("参数缺失");
        }

        String srcPath = null;
        String destPath = null;
        long start = System.currentTimeMillis();
        try {
            String dir = normalizeDir(parent);
            JsonNode entry = findEntryInDirByFsId(dir, fileId);
            if (entry == null) {
                throw new BusinessException("文件不存在或不在当前目录");
            }
            srcPath = entry.has("path") ? entry.get("path").asText() : null;
            if (srcPath == null || srcPath.isBlank()) {
                throw new BusinessException("无法获取文件路径");
            }
            destPath = buildDestPath(srcPath, newName);

            logStreamService.info("BAIDU_PAN_FILE_OP", "rename", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "rename",
                    "fileId", fileId,
                    "srcPath", srcPath,
                    "destPath", destPath
            ));
            Map<String, String> query = Map.of("opera", "rename");
            Map<String, String> form = new LinkedHashMap<>();
            form.put("async", "1");
            form.put("ondup", "overwrite");
            form.put("filelist", objectMapper.writeValueAsString(List.of(Map.of("path", srcPath, "newname", destPath))));

            apiClient.xpanFilePost("filemanager", query, form);

            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.RENAME)
                    .fileName(newName)
                    .cloudPath(destPath)
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .durationMs(System.currentTimeMillis() - start)
                    .errorMessage("oldPath=" + srcPath)
                    .build());

            logStreamService.info("BAIDU_PAN_FILE_OP", "rename_success", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "rename",
                    "fileId", fileId,
                    "destPath", destPath,
                    "durationMs", System.currentTimeMillis() - start
            ));
            return ApiResponse.success("重命名成功", true);
        } catch (Exception e) {
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.RENAME)
                    .fileName(newName)
                    .cloudPath(destPath != null ? destPath : (srcPath != null ? srcPath : fileId))
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage(e.getMessage())
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            log.error("百度网盘重命名失败", e);
            logStreamService.error("BAIDU_PAN_FILE_OP", "rename_failed", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "rename",
                    "fileId", fileId,
                    "srcPath", srcPath,
                    "destPath", destPath,
                    "error", e.getMessage(),
                    "durationMs", System.currentTimeMillis() - start
            ));
            return ApiResponse.error("重命名失败: " + e.getMessage());
        }
    }

    @PostMapping("/move")
    public ApiResponse<Boolean> move(@RequestBody Map<String, Object> request) {
        return manageFile("move", SyncHistory.OperationType.MOVE, request);
    }

    @PostMapping("/copy")
    public ApiResponse<Boolean> copy(@RequestBody Map<String, Object> request) {
        return manageFile("copy", SyncHistory.OperationType.COPY, request);
    }

    @PostMapping("/delete")
    public ApiResponse<Boolean> delete(@RequestBody Map<String, Object> request) {
        return manageFile("delete", SyncHistory.OperationType.DELETE_CLOUD, request);
    }

    @PostMapping("/mkdir")
    public ApiResponse<Boolean> mkdir(@RequestBody Map<String, Object> request) {
        String parent = String.valueOf(request.getOrDefault("parent_cid", "0"));
        String name = String.valueOf(request.getOrDefault("name", ""));
        if (name.isBlank()) return ApiResponse.error("参数缺失");
        String dir = normalizeDir(parent);
        String target = dir.endsWith("/") ? dir + name : dir + "/" + name;
        long start = System.currentTimeMillis();
        try {
            logStreamService.info("BAIDU_PAN_FILE_OP", "mkdir", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "mkdir",
                    "parent", parent,
                    "path", target
            ));
            Map<String, String> form = new LinkedHashMap<>();
            form.put("path", target);
            form.put("isdir", "1");
            form.put("rtype", "0");
            apiClient.xpanFilePost("create", null, form);

            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.MKDIR)
                    .fileName(name)
                    .cloudPath(target)
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            logStreamService.info("BAIDU_PAN_FILE_OP", "mkdir_success", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "mkdir",
                    "path", target,
                    "durationMs", System.currentTimeMillis() - start
            ));
            return ApiResponse.success("创建成功", true);
        } catch (Exception e) {
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.MKDIR)
                    .fileName(name)
                    .cloudPath(target)
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage(e.getMessage())
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            log.error("百度网盘创建文件夹失败", e);
            logStreamService.error("BAIDU_PAN_FILE_OP", "mkdir_failed", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "mkdir",
                    "path", target,
                    "error", e.getMessage(),
                    "durationMs", System.currentTimeMillis() - start
            ));
            return ApiResponse.error("创建失败: " + e.getMessage());
        }
    }

    @PostMapping("/download")
    public void download(@RequestBody Map<String, Object> request, HttpServletResponse response) {
        String fileId = String.valueOf(request.getOrDefault("file_id", ""));
        if (fileId.isBlank()) {
            writeJsonError(response, HttpServletResponse.SC_BAD_REQUEST, "参数缺失");
            return;
        }

        long start = System.currentTimeMillis();
        String fileName = "download_" + fileId;
        String cloudPath = fileId;
        Long fileSize = null;

        try {
            OAuthToken token = oAuthService.getActiveToken(StorageProvider.BAIDU_PAN)
                    .orElseThrow(() -> new BusinessException("没有可用的百度网盘授权账号"));

            JsonNode metas = apiClient.xpanMultimediaGet("filemetas", Map.of("fsids", "[" + fileId + "]", "dlink", "1"));
            JsonNode list = metas.has("list") ? metas.get("list") : null;
            if (list == null || !list.isArray() || list.size() == 0) {
                writeJsonError(response, HttpServletResponse.SC_NOT_FOUND, "文件不存在");
                return;
            }
            JsonNode meta = list.get(0);
            if (meta.has("filename")) fileName = meta.get("filename").asText(fileName);
            if (meta.has("size")) fileSize = meta.get("size").asLong();
            if (meta.has("path")) cloudPath = meta.get("path").asText(cloudPath);
            String dlink = meta.has("dlink") ? meta.get("dlink").asText() : null;
            if (dlink == null || dlink.isBlank()) {
                writeJsonError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "Missing dlink");
                return;
            }

            String finalUrl = appendAccessToken(dlink, token.getAccessToken());
            logStreamService.info("BAIDU_PAN_FILE_OP", "download", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "download",
                    "fileId", fileId,
                    "path", cloudPath,
                    "fileName", fileName,
                    "size", fileSize
            ));

            HttpRequest httpReq = HttpRequest.newBuilder()
                    .uri(URI.create(finalUrl))
                    .timeout(Duration.ofMinutes(30))
                    .header("User-Agent", "pan.baidu.com")
                    .GET()
                    .build();
            HttpResponse<java.io.InputStream> httpResp = sendDownloadFollowRedirects(httpReq, token.getAccessToken());
            if (httpResp.statusCode() != 200) {
                writeJsonError(response, HttpServletResponse.SC_BAD_GATEWAY, "下载失败: HTTP " + httpResp.statusCode());
                return;
            }

            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20"));

            try (java.io.InputStream is = httpResp.body(); java.io.OutputStream os = response.getOutputStream()) {
                byte[] buf = new byte[8192];
                int len;
                while ((len = is.read(buf)) != -1) {
                    os.write(buf, 0, len);
                }
                os.flush();
            }

            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.DOWNLOAD)
                    .fileName(fileName)
                    .localPath("Browser Download")
                    .cloudPath(cloudPath)
                    .fileSize(fileSize)
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            logStreamService.info("BAIDU_PAN_FILE_OP", "download_success", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "download",
                    "fileId", fileId,
                    "path", cloudPath,
                    "fileName", fileName,
                    "durationMs", System.currentTimeMillis() - start
            ));
        } catch (Exception e) {
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.DOWNLOAD)
                    .fileName(fileName)
                    .localPath("Browser Download")
                    .cloudPath(cloudPath)
                    .fileSize(fileSize)
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage(e.getMessage())
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            logStreamService.error("BAIDU_PAN_FILE_OP", "download_failed", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "download",
                    "fileId", fileId,
                    "path", cloudPath,
                    "fileName", fileName,
                    "error", e.getMessage(),
                    "durationMs", System.currentTimeMillis() - start
            ));
            writeJsonError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, e.getMessage());
        }
    }

    private HttpResponse<java.io.InputStream> sendDownloadFollowRedirects(HttpRequest initialRequest, String accessToken) throws Exception {
        HttpRequest req = initialRequest;
        URI currentUri = initialRequest.uri();
        int maxRedirects = 5;
        for (int i = 0; i <= maxRedirects; i++) {
            HttpResponse<java.io.InputStream> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofInputStream());
            int sc = resp.statusCode();
            if (sc == 200) {
                return resp;
            }
            if (!isRedirectStatus(sc)) {
                try {
                    resp.body().close();
                } catch (Exception ignored) {
                }
                return resp;
            }
            String location = resp.headers().firstValue("Location").orElse(null);
            try {
                resp.body().close();
            } catch (Exception ignored) {
            }
            if (location == null || location.isBlank()) {
                return resp;
            }
            URI nextUri = resolveRedirectUri(currentUri, location);
            String nextUrl = nextUri.toString();
            if (accessToken != null && !accessToken.isBlank() && !nextUrl.contains("access_token=")) {
                nextUrl = appendAccessToken(nextUrl, accessToken);
                nextUri = URI.create(nextUrl);
            }
            currentUri = nextUri;
            req = HttpRequest.newBuilder()
                    .uri(nextUri)
                    .timeout(Duration.ofMinutes(30))
                    .header("User-Agent", "pan.baidu.com")
                    .GET()
                    .build();
        }
        return httpClient.send(req, HttpResponse.BodyHandlers.ofInputStream());
    }

    private boolean isRedirectStatus(int statusCode) {
        return statusCode == 301 || statusCode == 302 || statusCode == 303 || statusCode == 307 || statusCode == 308;
    }

    private URI resolveRedirectUri(URI base, String location) throws Exception {
        try {
            URI loc = URI.create(location);
            if (loc.isAbsolute()) {
                return loc;
            }
            if (base != null) {
                return base.resolve(loc);
            }
        } catch (Exception ignored) {
        }
        URL u = base != null ? base.toURL() : null;
        if (u != null) {
            return new URL(u, location).toURI();
        }
        return URI.create(location);
    }

    private void writeJsonError(HttpServletResponse response, int status, String message) {
        try {
            if (response == null) return;
            if (!response.isCommitted()) {
                response.resetBuffer();
            }
            response.setStatus(status);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.error(message)));
            response.flushBuffer();
        } catch (Exception ignored) {
        }
    }

    private ApiResponse<Boolean> manageFile(String opera, SyncHistory.OperationType opType, Map<String, Object> request) {
        String toCid = request.get("to_cid") != null ? String.valueOf(request.get("to_cid")) : null;
        String idsStr = request.get("file_ids") != null ? String.valueOf(request.get("file_ids")) : null;
        Object filesObj = request.get("files");
        long start = System.currentTimeMillis();

        List<Map<String, Object>> files = new ArrayList<>();
        try {
            if (filesObj instanceof List) {
                files = objectMapper.convertValue(filesObj, new TypeReference<List<Map<String, Object>>>() {});
            }
        } catch (Exception ignored) {
        }

        List<String> fsIds = idsStr != null && !idsStr.isBlank() ? Arrays.asList(idsStr.split(",")) : List.of();
        if (fsIds.isEmpty() && (files == null || files.isEmpty())) {
            return ApiResponse.error("参数缺失");
        }

        try {
            logStreamService.info("BAIDU_PAN_FILE_OP", opera, Map.of(
                    "provider", "BAIDU_PAN",
                    "op", opera,
                    "fileCount", files != null ? files.size() : 0,
                    "toCid", toCid,
                    "fsIdCount", fsIds.size()
            ));
            Map<String, String> query = new LinkedHashMap<>();
            query.put("opera", opera);
            Map<String, String> form = new LinkedHashMap<>();
            form.put("async", "1");
            if ("copy".equals(opera) || "move".equals(opera) || "rename".equals(opera)) {
                form.put("ondup", "overwrite");
            }

            if ("delete".equals(opera)) {
                List<String> paths = new ArrayList<>();
                for (Map<String, Object> f : files) {
                    Object path = f.get("path");
                    if (path != null) paths.add(String.valueOf(path));
                }
                if (paths.isEmpty()) {
                    for (String id : fsIds) {
                        paths.add(resolvePathByFsId(id));
                    }
                }
                form.put("filelist", objectMapper.writeValueAsString(paths));
            } else {
                String dest = null;
                if ("copy".equals(opera) || "move".equals(opera)) {
                    dest = normalizeDir(toCid);
                }
                List<Map<String, Object>> filelist = new ArrayList<>();
                for (Map<String, Object> f : files) {
                    String path = f.get("path") != null ? String.valueOf(f.get("path")) : null;
                    if (path == null || path.isBlank()) continue;
                    Map<String, Object> one = new LinkedHashMap<>();
                    one.put("path", path);
                    if (dest != null) one.put("dest", dest);
                    filelist.add(one);
                }
                form.put("filelist", objectMapper.writeValueAsString(filelist));
            }

            apiClient.xpanFilePost("filemanager", query, form);

            for (Map<String, Object> f : files) {
                String name = f.get("name") != null ? String.valueOf(f.get("name")) : (f.get("fn") != null ? String.valueOf(f.get("fn")) : null);
                String path = f.get("path") != null ? String.valueOf(f.get("path")) : null;
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.BAIDU_PAN)
                        .cloudAccountId(BAIDU_ACCOUNT_ID)
                        .operationType(opType)
                        .fileName(name != null ? name : (path != null ? path : ""))
                        .cloudPath(path != null ? path : (toCid != null ? toCid : ""))
                        .status(SyncHistory.OperationStatus.SUCCESS)
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
            }

            logStreamService.info("BAIDU_PAN_FILE_OP", opera + "_success", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", opera,
                    "fileCount", files != null ? files.size() : 0,
                    "durationMs", System.currentTimeMillis() - start
            ));
            return ApiResponse.success(true);
        } catch (Exception e) {
            for (Map<String, Object> f : files) {
                String name = f.get("name") != null ? String.valueOf(f.get("name")) : (f.get("fn") != null ? String.valueOf(f.get("fn")) : null);
                String path = f.get("path") != null ? String.valueOf(f.get("path")) : null;
                historyRepository.save(SyncHistory.builder()
                        .syncTaskId(0L)
                        .provider(StorageProvider.BAIDU_PAN)
                        .cloudAccountId(BAIDU_ACCOUNT_ID)
                        .operationType(opType)
                        .fileName(name != null ? name : (path != null ? path : ""))
                        .cloudPath(path != null ? path : (toCid != null ? toCid : ""))
                        .status(SyncHistory.OperationStatus.FAILED)
                        .errorMessage(e.getMessage())
                        .durationMs(System.currentTimeMillis() - start)
                        .build());
            }
            logStreamService.error("BAIDU_PAN_FILE_OP", opera + "_failed", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", opera,
                    "fileCount", files != null ? files.size() : 0,
                    "toCid", toCid,
                    "error", e.getMessage(),
                    "durationMs", System.currentTimeMillis() - start
            ));
            return ApiResponse.error(opera + "失败: " + e.getMessage());
        }
    }

    private String normalizeDir(String cid) {
        if (cid == null || cid.isBlank() || "0".equals(cid)) return "/";
        String d = cid.trim();
        if (!d.startsWith("/")) d = "/" + d;
        return d;
    }

    private Map<String, Object> adaptListItem(JsonNode it) {
        Map<String, Object> m = objectMapper.convertValue(it, new TypeReference<Map<String, Object>>() {});
        String filename = it.has("server_filename") ? it.get("server_filename").asText() : (it.has("filename") ? it.get("filename").asText() : null);
        String path = it.has("path") ? it.get("path").asText() : null;
        long fsId = it.has("fs_id") ? it.get("fs_id").asLong() : 0L;
        boolean isDir = it.has("isdir") && it.get("isdir").asInt() == 1;
        long size = it.has("size") ? it.get("size").asLong() : 0L;
        long mtime = it.has("server_mtime") ? it.get("server_mtime").asLong() : (it.has("server_mtime") ? it.get("server_mtime").asLong() : 0L);
        m.put("fn", filename);
        m.put("fid", String.valueOf(fsId));
        m.put("path", path);
        m.put("isDir", isDir);
        m.put("size", size);
        m.put("upt", mtime);
        m.put("name", filename);
        m.put("id", String.valueOf(fsId));
        return m;
    }

    private JsonNode findEntryInDirByFsId(String dir, String fsId) throws Exception {
        int start = 0;
        int limit = 1000;
        while (true) {
            Map<String, String> q = new LinkedHashMap<>();
            q.put("dir", dir);
            q.put("start", String.valueOf(start));
            q.put("limit", String.valueOf(limit));
            q.put("web", "0");
            JsonNode json = apiClient.xpanFileGet("list", q);
            JsonNode list = json.has("list") ? json.get("list") : null;
            if (list == null || !list.isArray() || list.size() == 0) return null;
            for (JsonNode it : list) {
                if (it.has("fs_id") && fsId.equals(String.valueOf(it.get("fs_id").asLong()))) {
                    return it;
                }
            }
            if (list.size() < limit) return null;
            start += limit;
        }
    }

    private String buildDestPath(String srcPath, String newName) {
        if (srcPath == null) return null;
        int idx = srcPath.lastIndexOf('/');
        if (idx < 0) return "/" + newName;
        String parent = idx == 0 ? "/" : srcPath.substring(0, idx);
        return (parent.endsWith("/") ? parent : parent + "/") + newName;
    }

    private String appendAccessToken(String url, String accessToken) {
        if (url == null) return null;
        if (accessToken == null || accessToken.isBlank()) return url;
        if (url.contains("access_token=")) return url;
        return url + (url.contains("?") ? "&" : "?") + "access_token=" + URLEncoder.encode(accessToken, StandardCharsets.UTF_8);
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Boolean> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(defaultValue = "0") String cid,
            @RequestParam(required = false) String filename,
            @RequestParam(required = false) Long speedLimitKBps
    ) {
        if (file == null || file.isEmpty()) return ApiResponse.error("文件为空");
        Long maxMb = syncProperties.getManualUploadMaxSizeMB();
        if (maxMb != null && maxMb > 0 && file.getSize() > maxMb * 1024 * 1024) {
            return ApiResponse.error("文件超过最大上传限制: " + maxMb + "MB");
        }
        String dir = normalizeDir(cid);
        String name = filename != null && !filename.isBlank() ? filename : (file.getOriginalFilename() != null ? file.getOriginalFilename() : ("upload_" + System.currentTimeMillis()));
        String remotePath = (dir.endsWith("/") ? dir : dir + "/") + name;
        long start = System.currentTimeMillis();
        java.nio.file.Path tempFile = null;
        try {
            oAuthService.getActiveToken(StorageProvider.BAIDU_PAN)
                    .orElseThrow(() -> new BusinessException("没有可用的百度网盘授权账号"));
            ensureBaiduDirectories(remotePath, new HashSet<>());
            tempFile = java.nio.file.Files.createTempFile("baidu-upload-", "-" + name.replaceAll("[\\\\/:*?\"<>|]", "_"));
            file.transferTo(tempFile.toFile());
            logStreamService.info("BAIDU_PAN_FILE_OP", "upload", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "upload",
                    "path", remotePath,
                    "fileName", name,
                    "size", file.getSize()
            ));
            baiduPanUploadService.upload(tempFile, remotePath, speedLimitKBps, null);
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.UPLOAD)
                    .fileName(name)
                    .cloudPath(remotePath)
                    .fileSize(file.getSize())
                    .status(SyncHistory.OperationStatus.SUCCESS)
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            logStreamService.info("BAIDU_PAN_FILE_OP", "upload_success", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "upload",
                    "path", remotePath,
                    "fileName", name,
                    "size", file.getSize(),
                    "durationMs", System.currentTimeMillis() - start
            ));
            return ApiResponse.success("上传成功", true);
        } catch (Exception e) {
            historyRepository.save(SyncHistory.builder()
                    .syncTaskId(0L)
                    .provider(StorageProvider.BAIDU_PAN)
                    .cloudAccountId(BAIDU_ACCOUNT_ID)
                    .operationType(SyncHistory.OperationType.UPLOAD)
                    .fileName(name)
                    .cloudPath(remotePath)
                    .fileSize(file.getSize())
                    .status(SyncHistory.OperationStatus.FAILED)
                    .errorMessage(e.getMessage())
                    .durationMs(System.currentTimeMillis() - start)
                    .build());
            logStreamService.error("BAIDU_PAN_FILE_OP", "upload_failed", Map.of(
                    "provider", "BAIDU_PAN",
                    "op", "upload",
                    "path", remotePath,
                    "fileName", name,
                    "size", file.getSize(),
                    "error", e.getMessage(),
                    "durationMs", System.currentTimeMillis() - start
            ));
            return ApiResponse.error("上传失败: " + e.getMessage());
        } finally {
            if (tempFile != null) {
                try {
                    java.nio.file.Files.deleteIfExists(tempFile);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private void ensureBaiduDirectories(String remoteFilePath, Set<String> createdDirs) {
        if (remoteFilePath == null) return;
        String path = remoteFilePath;
        int idx = path.lastIndexOf('/');
        if (idx <= 0) return;
        String dir = path.substring(0, idx);
        String[] parts = dir.split("/");
        StringBuilder cur = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.isBlank()) continue;
            cur.append("/").append(p);
            String d = cur.toString();
            if (createdDirs.contains(d)) continue;
            try {
                Map<String, String> form = new LinkedHashMap<>();
                form.put("path", d);
                form.put("isdir", "1");
                form.put("rtype", "0");
                apiClient.xpanFilePost("create", null, form);
            } catch (Exception ignored) {
            }
            createdDirs.add(d);
        }
    }

    private String resolvePathByFsId(String fsId) {
        log.warn("尝试通过 fs_id 解析路径，但百度网盘 API 需要完整路径进行移动操作。fsId: {}", fsId);
        return fsId;
    }
}
