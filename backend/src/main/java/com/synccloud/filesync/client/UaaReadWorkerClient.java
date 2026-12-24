package com.synccloud.filesync.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.NovelChapterImagePayload;
import com.synccloud.filesync.dto.UaaBookItemDTO;
import com.synccloud.filesync.dto.UaaBookSearchResultDTO;
import com.synccloud.filesync.dto.UaaWorkerCatalog;
import com.synccloud.filesync.dto.UaaWorkerChapterContent;
import com.synccloud.filesync.dto.UaaWorkerIntro;
import com.synccloud.filesync.exception.UaaReadException;
import com.synccloud.filesync.service.CrawlerReadProxyProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 调用 worker 的同步阅读接口（POST /internal/uaa/{search,catalog,chapter}）。
 * 见 md/UAA在线阅读按需入库方案.md §4.3 / §6.5。
 */
@Slf4j
@Service
public class UaaReadWorkerClient {
    public static final String ERR_WORKER_OFFLINE = "UAA_WORKER_OFFLINE";
    public static final String ERR_ACCOUNT_UNAVAILABLE = "UAA_ACCOUNT_UNAVAILABLE";
    public static final String ERR_PLACEHOLDER = "UAA_PLACEHOLDER";
    public static final String ERR_DAILY_QUOTA = "UAA_DAILY_QUOTA_EXHAUSTED";
    public static final String ERR_FETCH_FAILED = "UAA_FETCH_FAILED";

    private final RestTemplate restTemplate;
    private final RestTemplate chapterRestTemplate;
    /** 图片下载可能较大：CDN 单张 2~3MB 直连要 7~11s，worker 侧预算 60s，这里留 65s 不与它抢。 */
    private final RestTemplate imageRestTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    /** 在线阅读代理来源：站点代理 > 直连（§A7.5）。 */
    private final CrawlerReadProxyProvider readProxyProvider;

    public UaaReadWorkerClient(RestTemplateBuilder builder,
                               ObjectMapper objectMapper,
                               CrawlerReadProxyProvider readProxyProvider,
                               @Value("${crawler.read-api.worker-url:${UAA_READ_WORKER_URL:http://novel-crawler-worker:8099}}") String baseUrl,
                               @Value("${crawler.read-api.connect-timeout-ms:3000}") long connectTimeoutMs,
                               @Value("${crawler.read-api.read-timeout-ms:22000}") long readTimeoutMs) {
        this.restTemplate = builder
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .readTimeout(Duration.ofMillis(readTimeoutMs))
                .build();
        // 正文在 worker 里与采集共用账户队列，允许排队及请求合计 90 秒。
        this.chapterRestTemplate = builder
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .readTimeout(Duration.ofMillis(Math.max(readTimeoutMs, 95000)))
                .build();
        this.imageRestTemplate = builder
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .readTimeout(Duration.ofMillis(Math.max(readTimeoutMs, 65000)))
                .build();
        this.objectMapper = objectMapper;
        this.readProxyProvider = readProxyProvider;
        this.baseUrl = baseUrl == null ? "" : baseUrl.strip().replaceAll("/+$", "");
    }

    public UaaBookSearchResultDTO search(String keyword, int page, int size, Long accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("keyword", keyword == null ? "" : keyword);
        body.put("page", page);
        body.put("size", size);
        body.put("accountId", accountId);
        Map<String, Object> raw = post("/internal/uaa/search", body);

        UaaBookSearchResultDTO result = new UaaBookSearchResultDTO();
        result.setPage(intValue(raw.get("currentPage"), page));
        result.setSize(intValue(raw.get("pageSize"), size));
        result.setTotalCount(intValue(raw.get("totalCount"), 0));
        result.setTotalPage(intValue(raw.get("totalPage"), 1));
        List<UaaBookItemDTO> items = new ArrayList<>();
        Object listRaw = raw.get("items");
        if (listRaw instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    items.add(toBookItem(map));
                }
            }
        }
        result.setItems(items);
        return result;
    }

    public UaaWorkerCatalog catalog(String novelId, Long accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("novelId", novelId);
        body.put("accountId", accountId);
        return convert(post("/internal/uaa/catalog", body), UaaWorkerCatalog.class);
    }

    /** 书目简介：拿封面（cdn.uameta.ai）与肉量，列表接口这两个字段不可信。 */
    public UaaWorkerIntro intro(String novelId, Long accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("novelId", novelId);
        body.put("accountId", accountId);
        return convert(post("/internal/uaa/intro", body), UaaWorkerIntro.class);
    }

    public UaaWorkerChapterContent chapter(String novelId, String chapterId, Long accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("novelId", novelId);
        body.put("chapterId", chapterId);
        body.put("accountId", accountId);
        return convert(post("/internal/uaa/chapter", body, CrawlerReadProxyProvider.UAA_SITE, chapterRestTemplate),
                UaaWorkerChapterContent.class);
    }

    /**
     * 账号会员信息（会员有效期）：worker 用该账号登录后请求 {@code /console/app/user/info}。
     * 只读接口，不占每日章节额度；游客模式账户 worker 会直接返回 400。
     */
    public Map<String, Object> userInfo(Long accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("accountId", accountId);
        return post("/internal/uaa/user-info", body);
    }

    // ----------------------------------------------- 账号运维（需求 3.3：改密）

    /**
     * 修改账户登录密码。UAA 侧不校验旧密码，worker 先用库里现有密码登录拿 token；
     * newPassword 需满足 UAA 的 6–18 位长度约束。
     * <p>
     * 478 图形验证码没有对应接口：验证码只能由人手动登录 UAA 提交，
     * 触发 478 后后端直接把账户置为「待人工处理」并停止调度。
     */
    public Map<String, Object> changePassword(Long accountId, String oldPassword, String newPassword) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("accountId", accountId);
        body.put("oldPassword", oldPassword == null ? "" : oldPassword);
        body.put("password", newPassword);
        return post("/internal/uaa/account/password", body);
    }

    // ------------------------------------------------------------------ 漫画

    /** 漫画搜索：必须同时带 page + size（缺参 UAA 侧直接 HTTP 500）。 */
    public Map<String, Object> comicSearch(String keyword, int page, int size, Long accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("keyword", keyword == null ? "" : keyword);
        body.put("page", Math.max(1, page));
        body.put("size", size <= 0 ? 20 : size);
        body.put("accountId", accountId);
        return post("/internal/uaa/comic/search", body);
    }

    public Map<String, Object> comicCatalog(String comicId, Long accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("comicId", comicId);
        body.put("novelId", comicId);
        body.put("accountId", accountId);
        return post("/internal/uaa/comic/catalog", body);
    }

    /** 漫画单话图片；locked=true 表示游客态只有预览图，不能当作完整内容入库。 */
    public Map<String, Object> comicChapter(String chapterId, Long accountId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chapterId", chapterId);
        body.put("accountId", accountId);
        return post("/internal/uaa/comic/chapter", body, CrawlerReadProxyProvider.UAA_SITE, chapterRestTemplate);
    }

    /**
     * 图片下载委托给 worker：代理按图片所属 siteCode 解析（pixiv 用站点代理、UAA 用 UAA 站点代理），
     * 由 worker 复用采集侧的 uaa.DownloadImage，后端不再自己建 HttpClient。
     */
    public Map<String, Object> downloadImage(String url, String siteCode, String referer, String cookie) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("url", url);
        body.put("siteCode", siteCode);
        body.put("referer", (referer == null || referer.isBlank()) ? defaultReferer(url) : referer);
        body.put("cookie", cookie == null ? "" : cookie);
        return post("/internal/image/download", body, siteCode, imageRestTemplate);
    }

    /** 图片 CDN 常校验 Referer：默认用图片域名根，pixiv 图片域要用主站 Referer。 */
    private static String defaultReferer(String url) {
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host == null) return "";
            if (host.endsWith("pximg.net")) return "https://www.pixiv.net/";
            return uri.getScheme() + "://" + host + "/";
        } catch (Exception e) {
            return "";
        }
    }

    public record Illustrations(String sourceId, String original, String contentText, String contentHash,
                                List<NovelChapterImagePayload> images) {}

    public Illustrations pixivIllustrations(String novelId, String profileId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("novelId", novelId);
        body.put("profileId", profileId);
        return convert(post("/internal/pixiv/illustrations", body, "pixiv", chapterRestTemplate), Illustrations.class);
    }

    private Map<String, Object> post(String path, Map<String, Object> body) {
        return post(path, body, CrawlerReadProxyProvider.UAA_SITE, restTemplate);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> post(String path, Map<String, Object> body, String siteCode, RestTemplate template) {
        if (baseUrl.isBlank()) {
            throw new UaaReadException("在线阅读服务未配置", ERR_WORKER_OFFLINE);
        }
        // 代理只来自页面 crawler_proxy 配置：后端按站点解析后随内部请求下发，worker 不读环境变量。
        body.putAll(readProxyProvider.requestFields(siteCode));
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        try {
            ResponseEntity<Map> response = template.exchange(
                    baseUrl + path, HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
            Map<String, Object> raw = response.getBody();
            return raw == null ? Map.of() : (Map<String, Object>) raw;
        } catch (HttpStatusCodeException e) {
            throw mapStatusError(path, e);
        } catch (ResourceAccessException e) {
            log.warn("worker 阅读接口不可达 path={} err={}", path, e.getMessage());
            throw new UaaReadException("在线阅读服务未启动或超时，请稍后重试", ERR_WORKER_OFFLINE, e);
        } catch (RestClientException e) {
            log.warn("worker 阅读接口调用失败 path={} err={}", path, e.getMessage());
            throw new UaaReadException("在线阅读服务调用失败: " + e.getMessage(), ERR_FETCH_FAILED, e);
        }
    }

    private UaaReadException mapStatusError(String path, HttpStatusCodeException e) {
        int status = e.getStatusCode().value();
        String message = extractMessage(e.getResponseBodyAsString());
        log.info("worker 阅读接口返回异常 path={} status={} msg={}", path, status, message);
        return switch (status) {
            case 401, 409 -> new UaaReadException(
                    message.isBlank() ? "所选账户不可用，请重新选择" : message, ERR_ACCOUNT_UNAVAILABLE);
            case 422 -> new UaaReadException(
                    message.isBlank() ? "该账户额度不足或返回占位内容，请换账户" : message, ERR_PLACEHOLDER);
            case 429 -> new UaaReadException(
                    message.isBlank() ? "该账户今日阅读额度已用尽，请换账户或明天再试" : message, ERR_DAILY_QUOTA);
            case 503 -> new UaaReadException(
                    message.isBlank() ? "在线阅读服务暂不可用" : message, ERR_WORKER_OFFLINE);
            default -> new UaaReadException(
                    message.isBlank() ? "获取在线正文失败（HTTP " + status + "）" : message, ERR_FETCH_FAILED);
        };
    }

    private String extractMessage(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        try {
            Map<?, ?> map = objectMapper.readValue(body, Map.class);
            Object message = map.get("error");
            if (message == null) {
                message = map.get("message");
            }
            return message == null ? "" : String.valueOf(message).strip();
        } catch (Exception ignored) {
            return body.strip();
        }
    }

    private <T> T convert(Map<String, Object> raw, Class<T> type) {
        return objectMapper.convertValue(raw, type);
    }

    private UaaBookItemDTO toBookItem(Map<?, ?> map) {
        return UaaBookItemDTO.builder()
                .novelId(stringValue(map.get("novelId")))
                .title(stringValue(map.get("title")))
                .author(stringValue(map.get("author")))
                .category(stringValue(map.get("category")))
                .coverUrl(stringValue(map.get("coverUrl")))
                .intro(stringValue(map.get("intro")))
                .pornRate(doubleValue(map.get("pornRate")))
                .latestChapter(stringValue(map.get("latestChapter")))
                .finished(Boolean.TRUE.equals(map.get("finished")))
                .build();
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private Double doubleValue(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        try {
            return value == null ? null : Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private int intValue(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? fallback : Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
