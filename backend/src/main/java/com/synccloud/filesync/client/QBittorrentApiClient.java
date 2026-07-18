package com.synccloud.filesync.client;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.entity.QBittorrentAccount;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Collections;
import java.util.List;
import java.util.Map;

@Slf4j
public class QBittorrentApiClient {
    private final QBittorrentAccount account;
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private String cookie;

    public QBittorrentApiClient(QBittorrentAccount account) {
        this.account = account;
        this.objectMapper = new ObjectMapper();
        this.objectMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(30000);
        this.restTemplate = new RestTemplate(factory);
    }

    public boolean login() {
        try {
            String url = account.getServerUrl() + "/api/v2/auth/login";
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("username", account.getUsername());
            body.add("password", account.getPassword());

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);

            if (response.getStatusCode().is2xxSuccessful()) {
                cookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
                return true;
            }
            return false;
        } catch (Exception e) {
            log.error("qBittorrent登录失败: {}", e.getMessage());
            return false;
        }
    }

    public CallResult addTorrentAdvanced(AddTorrentOptions options) {
        try {
            if (options == null || options.getUrls() == null || options.getUrls().isBlank()) {
                return CallResult.fail("urls不能为空");
            }
            String apiUrl = account.getServerUrl() + "/api/v2/torrents/add";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("urls", options.getUrls());
            if (options.getSavePath() != null && !options.getSavePath().isBlank()) {
                body.add("savepath", options.getSavePath());
            }
            if (options.getCategory() != null && !options.getCategory().isBlank()) {
                body.add("category", options.getCategory());
            }
            if (options.getTags() != null && !options.getTags().isBlank()) {
                body.add("tags", options.getTags());
            }
            if (options.getPaused() != null) {
                body.add("paused", String.valueOf(options.getPaused()));
            }
            if (options.getSkipChecking() != null) {
                body.add("skip_checking", String.valueOf(options.getSkipChecking()));
            }
            if (options.getSequentialDownload() != null) {
                body.add("sequentialDownload", String.valueOf(options.getSequentialDownload()));
            }
            if (options.getFirstLastPiecePrio() != null) {
                body.add("firstLastPiecePrio", String.valueOf(options.getFirstLastPiecePrio()));
            }
            if (options.getAutoTmm() != null) {
                body.add("autoTMM", String.valueOf(options.getAutoTmm()));
            }
            if (options.getContentLayout() != null && !options.getContentLayout().isBlank()) {
                body.add("contentLayout", options.getContentLayout());
            }
            if (options.getDlLimit() != null && options.getDlLimit() >= 0) {
                body.add("dlLimit", String.valueOf(options.getDlLimit()));
            }
            if (options.getUpLimit() != null && options.getUpLimit() >= 0) {
                body.add("upLimit", String.valueOf(options.getUpLimit()));
            }
            if (options.getRatioLimit() != null && options.getRatioLimit() >= 0) {
                body.add("ratioLimit", String.valueOf(options.getRatioLimit()));
            }
            if (options.getSeedingTimeLimit() != null && options.getSeedingTimeLimit() >= 0) {
                body.add("seedingTimeLimit", String.valueOf(options.getSeedingTimeLimit()));
            }

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(apiUrl, request, String.class);
            if (response.getStatusCode().is2xxSuccessful()) {
                return CallResult.ok(response.getBody());
            }
            return CallResult.fail("HTTP " + response.getStatusCode());
        } catch (Exception e) {
            return CallResult.fail(e.getMessage());
        }
    }

    public CallResult addTorrentFromFile(byte[] torrentData, String savePath, String category, AddTorrentOptions options) {
        try {
            String apiUrl = account.getServerUrl() + "/api/v2/torrents/add";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.MULTIPART_FORM_DATA);

            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("torrents", new org.springframework.core.io.ByteArrayResource(torrentData) {
                @Override
                public String getFilename() {
                    return "torrent.torrent";
                }
            });
            if (savePath != null && !savePath.isEmpty()) {
                body.add("savepath", savePath);
            }
            if (category != null && !category.isEmpty()) {
                body.add("category", category);
            }
            if (options != null) {
                putIfPresent(body, "tags", options.getTags());
                putIfPresent(body, "contentLayout", options.getContentLayout());
                putIfPresent(body, "paused", options.getPaused());
                putIfPresent(body, "skip_checking", options.getSkipChecking());
                putIfPresent(body, "sequentialDownload", options.getSequentialDownload());
                putIfPresent(body, "firstLastPiecePrio", options.getFirstLastPiecePrio());
                putIfPresent(body, "autoTMM", options.getAutoTmm());
                putIfPresent(body, "dlLimit", options.getDlLimit());
                putIfPresent(body, "upLimit", options.getUpLimit());
                putIfPresent(body, "ratioLimit", options.getRatioLimit());
                putIfPresent(body, "seedingTimeLimit", options.getSeedingTimeLimit());
            }

            HttpEntity<MultiValueMap<String, Object>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(apiUrl, request, String.class);
            if (response.getStatusCode().is2xxSuccessful()) {
                return CallResult.ok(response.getBody());
            }
            return CallResult.fail("HTTP " + response.getStatusCode());
        } catch (Exception e) {
            return CallResult.fail(e.getMessage());
        }
    }

    public List<TorrentInfo> getTorrents() {
        try {
            String url = account.getServerUrl() + "/api/v2/torrents/info";
            HttpEntity<Void> request = createRequest();
            ResponseEntity<TorrentInfo[]> response = restTemplate.exchange(
                    url, HttpMethod.GET, request, TorrentInfo[].class);
            
            if (response.getBody() != null) {
                return List.of(response.getBody());
            }
            return Collections.emptyList();
        } catch (Exception e) {
            log.error("获取种子列表失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    public List<TorrentInfo> getTorrents(Map<String, String> query) {
        try {
            UriComponentsBuilder b = UriComponentsBuilder.fromUriString(account.getServerUrl() + "/api/v2/torrents/info");
            if (query != null) {
                query.forEach((k, v) -> {
                    if (k != null && v != null && !v.isBlank()) {
                        b.queryParam(k, v);
                    }
                });
            }
            String url = b.toUriString();
            HttpEntity<Void> request = createRequest();
            ResponseEntity<TorrentInfo[]> response = restTemplate.exchange(url, HttpMethod.GET, request, TorrentInfo[].class);
            if (response.getBody() != null) {
                return List.of(response.getBody());
            }
            return Collections.emptyList();
        } catch (Exception e) {
            log.error("获取种子列表失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    public TorrentInfo getTorrent(String hash) {
        try {
            String url = account.getServerUrl() + "/api/v2/torrents/properties?hash=" + hash;
            HttpEntity<Void> request = createRequest();
            ResponseEntity<TorrentInfo> response = restTemplate.exchange(
                    url, HttpMethod.GET, request, TorrentInfo.class);
            return response.getBody();
        } catch (Exception e) {
            log.error("获取种子详情失败: {}", e.getMessage());
            return null;
        }
    }

    public List<TorrentFile> getTorrentFiles(String hash) {
        try {
            String url = account.getServerUrl() + "/api/v2/torrents/files?hash=" + hash;
            HttpEntity<Void> request = createRequest();
            ResponseEntity<TorrentFile[]> response = restTemplate.exchange(
                    url, HttpMethod.GET, request, TorrentFile[].class);
            
            if (response.getBody() != null) {
                return List.of(response.getBody());
            }
            return Collections.emptyList();
        } catch (Exception e) {
            log.error("获取种子文件列表失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    public boolean addTorrent(String url, String savePath, String category) {
        try {
            String apiUrl = account.getServerUrl() + "/api/v2/torrents/add";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("urls", url);
            if (savePath != null && !savePath.isEmpty()) {
                body.add("savepath", savePath);
            }
            if (category != null && !category.isEmpty()) {
                body.add("category", category);
            }

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(apiUrl, request, String.class);
            return response.getStatusCode().is2xxSuccessful();
        } catch (Exception e) {
            log.error("添加种子失败: {}", e.getMessage());
            return false;
        }
    }

    public boolean addTorrentFromFile(byte[] torrentData, String savePath, String category) {
        try {
            String apiUrl = account.getServerUrl() + "/api/v2/torrents/add";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.MULTIPART_FORM_DATA);

            MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
            body.add("torrents", new org.springframework.core.io.ByteArrayResource(torrentData) {
                @Override
                public String getFilename() {
                    return "torrent.torrent";
                }
            });
            if (savePath != null && !savePath.isEmpty()) {
                body.add("savepath", savePath);
            }
            if (category != null && !category.isEmpty()) {
                body.add("category", category);
            }

            HttpEntity<MultiValueMap<String, Object>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(apiUrl, request, String.class);
            return response.getStatusCode().is2xxSuccessful();
        } catch (Exception e) {
            log.error("添加种子文件失败: {}", e.getMessage());
            return false;
        }
    }

    public Map<String, Object> getPreferences() {
        try {
            String url = account.getServerUrl() + "/api/v2/app/preferences";
            HttpEntity<Void> request = createRequest();
            ResponseEntity<Map> response = restTemplate.exchange(url, HttpMethod.GET, request, Map.class);
            return response.getBody() != null ? response.getBody() : Collections.emptyMap();
        } catch (Exception e) {
            log.error("获取偏好设置失败: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    public CallResult setPreferences(Map<String, Object> preferences) {
        try {
            String url = account.getServerUrl() + "/api/v2/app/setPreferences";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
            String json = objectMapper.writeValueAsString(preferences != null ? preferences : Collections.emptyMap());
            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("json", json);
            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            if (response.getStatusCode().is2xxSuccessful()) {
                return CallResult.ok(response.getBody());
            }
            return CallResult.fail("HTTP " + response.getStatusCode());
        } catch (Exception e) {
            return CallResult.fail(e.getMessage());
        }
    }

    public boolean deleteTorrent(String hash, boolean deleteFiles) {
        try {
            String url = account.getServerUrl() + "/api/v2/torrents/delete";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("hashes", hash);
            body.add("deleteFiles", String.valueOf(deleteFiles));

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            return response.getStatusCode().is2xxSuccessful();
        } catch (Exception e) {
            log.error("删除种子失败: {}", e.getMessage());
            return false;
        }
    }

    public boolean pauseTorrent(String hash) {
        try {
            return postTorrentHashesCommand("/api/v2/torrents/pause", "/api/v2/torrents/stop", hash);
        } catch (Exception e) {
            log.error("暂停种子失败: {}", e.getMessage());
            return false;
        }
    }

    public boolean resumeTorrent(String hash) {
        try {
            return postTorrentHashesCommand("/api/v2/torrents/resume", "/api/v2/torrents/start", hash);
        } catch (Exception e) {
            log.error("恢复种子失败: {}", e.getMessage());
            return false;
        }
    }

    private boolean postTorrentHashesCommand(String primaryPath, String fallbackPath, String hashes) {
        HttpHeaders headers = createHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("hashes", hashes);
        HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);

        String primaryUrl = account.getServerUrl() + primaryPath;
        try {
            ResponseEntity<String> response = restTemplate.postForEntity(primaryUrl, request, String.class);
            return response.getStatusCode().is2xxSuccessful();
        } catch (HttpClientErrorException.NotFound nf) {
            String fallbackUrl = account.getServerUrl() + fallbackPath;
            ResponseEntity<String> response = restTemplate.postForEntity(fallbackUrl, request, String.class);
            return response.getStatusCode().is2xxSuccessful();
        }
    }

    public boolean renameTorrent(String hash, String name) {
        try {
            String url = account.getServerUrl() + "/api/v2/torrents/rename";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("hash", hash);
            body.add("name", name);

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            return response.getStatusCode().is2xxSuccessful();
        } catch (Exception e) {
            log.error("重命名种子失败: {}", e.getMessage());
            return false;
        }
    }

    public Long getDownloadLimit() {
        try {
            String url = account.getServerUrl() + "/api/v2/transfer/downloadLimit";
            HttpEntity<Void> request = createRequest();
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.GET, request, String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) return null;
            return Long.parseLong(response.getBody().trim());
        } catch (Exception e) {
            log.error("获取全局下载限速失败: {}", e.getMessage());
            return null;
        }
    }

    public CallResult setDownloadLimit(long bytesPerSec) {
        try {
            String url = account.getServerUrl() + "/api/v2/transfer/setDownloadLimit";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("limit", String.valueOf(bytesPerSec));
            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            return response.getStatusCode().is2xxSuccessful() ? CallResult.ok(response.getBody()) : CallResult.fail("HTTP " + response.getStatusCode());
        } catch (Exception e) {
            return CallResult.fail(e.getMessage());
        }
    }

    public Long getUploadLimit() {
        try {
            String url = account.getServerUrl() + "/api/v2/transfer/uploadLimit";
            HttpEntity<Void> request = createRequest();
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.GET, request, String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) return null;
            return Long.parseLong(response.getBody().trim());
        } catch (Exception e) {
            log.error("获取全局上传限速失败: {}", e.getMessage());
            return null;
        }
    }

    public CallResult setUploadLimit(long bytesPerSec) {
        try {
            String url = account.getServerUrl() + "/api/v2/transfer/setUploadLimit";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("limit", String.valueOf(bytesPerSec));
            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            return response.getStatusCode().is2xxSuccessful() ? CallResult.ok(response.getBody()) : CallResult.fail("HTTP " + response.getStatusCode());
        } catch (Exception e) {
            return CallResult.fail(e.getMessage());
        }
    }

    public Integer getSpeedLimitsMode() {
        try {
            String url = account.getServerUrl() + "/api/v2/transfer/speedLimitsMode";
            HttpEntity<Void> request = createRequest();
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.GET, request, String.class);
            if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) return null;
            return Integer.parseInt(response.getBody().trim());
        } catch (Exception e) {
            log.error("获取限速模式失败: {}", e.getMessage());
            return null;
        }
    }

    public CallResult toggleSpeedLimitsMode() {
        try {
            String url = account.getServerUrl() + "/api/v2/transfer/toggleSpeedLimitsMode";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(new LinkedMultiValueMap<>(), headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            return response.getStatusCode().is2xxSuccessful() ? CallResult.ok(response.getBody()) : CallResult.fail("HTTP " + response.getStatusCode());
        } catch (Exception e) {
            return CallResult.fail(e.getMessage());
        }
    }

    public boolean setFilePriority(String hash, List<Integer> fileIds, int priority) {
        try {
            String url = account.getServerUrl() + "/api/v2/torrents/filePrio";
            HttpHeaders headers = createHeaders();
            headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);

            MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
            body.add("hash", hash);
            body.add("id", String.join("|", fileIds.stream().map(String::valueOf).toList()));
            body.add("priority", String.valueOf(priority));

            HttpEntity<MultiValueMap<String, String>> request = new HttpEntity<>(body, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, request, String.class);
            return response.getStatusCode().is2xxSuccessful();
        } catch (Exception e) {
            log.error("设置文件优先级失败: {}", e.getMessage());
            return false;
        }
    }

    public Map<String, Object> getTransferInfo() {
        try {
            String url = account.getServerUrl() + "/api/v2/transfer/info";
            HttpEntity<Void> request = createRequest();
            ResponseEntity<Map> response = restTemplate.exchange(
                    url, HttpMethod.GET, request, Map.class);
            return response.getBody();
        } catch (Exception e) {
            log.error("获取传输信息失败: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    public List<Map<String, Object>> getMainLog(Integer lastKnownId, Boolean normal, Boolean info, Boolean warning, Boolean critical) {
        try {
            UriComponentsBuilder b = UriComponentsBuilder.fromUriString(account.getServerUrl() + "/api/v2/log/main");
            if (lastKnownId != null) b.queryParam("last_known_id", lastKnownId);
            if (normal != null) b.queryParam("normal", normal);
            if (info != null) b.queryParam("info", info);
            if (warning != null) b.queryParam("warning", warning);
            if (critical != null) b.queryParam("critical", critical);
            String url = b.toUriString();
            HttpEntity<Void> request = createRequest();
            ResponseEntity<List> response = restTemplate.exchange(url, HttpMethod.GET, request, List.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return response.getBody();
            }
            return Collections.emptyList();
        } catch (Exception e) {
            log.error("获取qB日志失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    public List<String> getCategories() {
        try {
            String url = account.getServerUrl() + "/api/v2/torrents/categories";
            HttpEntity<Void> request = createRequest();
            ResponseEntity<Map> response = restTemplate.exchange(
                    url, HttpMethod.GET, request, Map.class);
            
            if (response.getBody() != null) {
                return response.getBody().keySet().stream().toList();
            }
            return Collections.emptyList();
        } catch (Exception e) {
            log.error("获取分类列表失败: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    private void putIfPresent(MultiValueMap<String, Object> body, String key, Object val) {
        if (val == null) return;
        if (val instanceof String) {
            String s = ((String) val).trim();
            if (s.isEmpty()) return;
            body.add(key, s);
            return;
        }
        body.add(key, String.valueOf(val));
    }

    private HttpHeaders createHeaders() {
        HttpHeaders headers = new HttpHeaders();
        if (cookie != null) {
            headers.add(HttpHeaders.COOKIE, cookie);
        }
        return headers;
    }

    private <T> HttpEntity<T> createRequest() {
        return new HttpEntity<>(createHeaders());
    }

    @Data
    public static class TorrentInfo {
        private String hash;
        private String name;
        private Long size;
        private Double progress;
        private Long dlspeed;
        private Long upspeed;
        private Long downloaded;
        private Long uploaded;
        private String state;
        private String savePath;
        private String category;
        private Long addedOn;
        private Long completionOn;
        private Double ratio;
        private Integer numLeechs;
        private Integer numSeeds;
        private String contentPath;
    }

    @Data
    public static class TorrentFile {
        private Integer index;
        private String name;
        private Long size;
        private Double progress;
        private Integer priority;
        private Boolean isSeed;
    }

    @Data
    public static class AddTorrentOptions {
        private String urls;
        private String savePath;
        private String category;
        private String tags;
        private Boolean paused;
        private Boolean skipChecking;
        private Boolean sequentialDownload;
        private Boolean firstLastPiecePrio;
        private Boolean autoTmm;
        private String contentLayout;
        private Long dlLimit;
        private Long upLimit;
        private Double ratioLimit;
        private Integer seedingTimeLimit;
    }

    @Data
    public static class CallResult {
        private boolean success;
        private String message;

        public static CallResult ok(String message) {
            CallResult r = new CallResult();
            r.success = true;
            r.message = message;
            return r;
        }

        public static CallResult fail(String message) {
            CallResult r = new CallResult();
            r.success = false;
            r.message = message;
            return r;
        }
    }
}
