package com.synccloud.filesync.reader.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.media.ImageObjectKey;
import com.synccloud.filesync.media.MediaObjectResolver;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.service.CrawlerReadProxyProvider;
import io.legado.app.help.ReaderSsrfGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * G31 图片代理：章节内白名单 + SSRF + Referer/Cookie + 图片类型校验 + ETag 缓存；全量下载不设大小上限。
 *
 * 只代理阅读器正文里出现过的图片；SSRF 复用内核的 ReaderSsrfGuard（与脚本 ajax 同一基线）。
 * A8：新增接口不做鉴权、仅内网使用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderImageProxyService {

    /** 代理结果：字节、规范化后的 Content-Type、弱 ETag。 */
    public record ImageResult(byte[] bytes, String contentType, String etag) {
    }

    /** 全量下载时不设大小上限；仅按响应头或文件头确认是图片。 */
    private static String normalizeImageContentType(String headerType, byte[] b) {
        String normalized = headerType.split(";")[0].trim().toLowerCase();
        if (normalized.startsWith("image/")) return normalized;
        if (b.length >= 3 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xD8 && (b[2] & 0xff) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 8 && (b[0] & 0xff) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F') {
            return "image/gif";
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        if (b.length >= 2 && b[0] == 'B' && b[1] == 'M') {
            return "image/bmp";
        }
        if (b.length >= 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p') {
            return "image/avif";
        }
        return null;
    }

    private record Fetched(byte[] bytes, String contentType) {
    }

    private final NovelChapterRepository chapterRepository;
    private final NovelArticleRepository articleRepository;
    private final UaaReadWorkerClient workerClient;
    private final MediaObjectResolver mediaResolver;
    private final Cache<String, ImageResult> cache = Caffeine.newBuilder()
            .maximumSize(300)
            .expireAfterWrite(Duration.ofHours(1))
            .build();

    public ImageResult fetch(String url, Long chapterId, String referer, String cookie) {
        return fetch(url, chapterId, referer, cookie, null);
    }

    /**
     * @param siteCode 调用方已知的归属站点（小说/封面所在的作品），优先于章节反查；
     *                 都没有时才退回书源伪站点 {@code rule}
     */
    public ImageResult fetch(String url, Long chapterId, String referer, String cookie, String siteCode) {
        String target = url == null ? "" : url.trim();
        assertSafe(target);
        assertInChapterWhitelist(target, chapterId);

        ImageResult cached = cache.getIfPresent(target);
        if (cached != null) return cached;

        String ownerSite = (siteCode != null && !siteCode.isBlank()) ? siteCode : siteCodeOf(chapterId);
        Fetched fetched = fetchViaWorker(target,
                CrawlerReadProxyProvider.imageSiteCode(ownerSite), referer, cookie);
        String etag = "W/\"" + hash(target + "|" + fetched.bytes().length + "|" + fetched.contentType()) + "\"";
        ImageResult result = new ImageResult(fetched.bytes(), fetched.contentType(), etag);
        cache.put(target, result);
        return result;
    }

    /**
     * 严格 worker-only：所有图片都由 worker 按「任务代理 &gt; 站点代理 &gt; 直连」下载，
     * 后端不再保留本地直连兜底（后端直连会绕过页面代理配置，pixiv 这类必须走代理的图床只会白失败）。
     * 没有 chapterId 的封面按域名归属站点（pixiv 图床 → pixiv 站点，其余 → rule）。
     */
    private Fetched fetchViaWorker(String url, String siteCode, String referer, String cookie) {
        try {
            Map<String, Object> response = workerClient.downloadImage(url, siteCode, referer, cookie);
            Object raw = response.get("base64");
            String base64 = raw == null ? "" : String.valueOf(raw);
            if (!base64.isBlank()) {
                byte[] bytes = Base64.getDecoder().decode(base64.replaceAll("\\s", ""));
                if (bytes.length > 0) {
                    String mime = normalizeImageContentType(
                            response.get("mimeType") == null ? "" : String.valueOf(response.get("mimeType")), bytes);
                    return new Fetched(bytes, mime == null ? "image/jpeg" : mime);
                }
            }
        } catch (Exception e) {
            log.warn("图片下载失败（worker）url={} site={} err={}", url, siteCode, e.getMessage());
            throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK,
                    "图片下载失败（worker 不可用）: " + e.getMessage(), e);
        }
        throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK, "图片下载失败（worker 返回空数据）");
    }

    private String siteCodeOf(Long chapterId) {
        if (chapterId == null) return CrawlerReadProxyProvider.RULE_SITE;
        try {
            return chapterRepository.findById(chapterId)
                    .map(NovelChapter::getArticleId)
                    .flatMap(articleRepository::findById)
                    .map(NovelArticle::getSiteCode)
                    .filter(code -> code != null && !code.isBlank())
                    .orElse(CrawlerReadProxyProvider.RULE_SITE);
        } catch (Exception e) {
            return CrawlerReadProxyProvider.RULE_SITE;
        }
    }

    /** G31：传入 chapterId 时，图片 URL 必须出现在该章节的图片清单里（V31 起用 image_object_keys，不再依赖 content_html）。 */
    private void assertInChapterWhitelist(String url, Long chapterId) {
        if (chapterId == null) return;
        NovelChapter chapter = chapterRepository.findById(chapterId).orElseThrow(() ->
                new ReaderEngineException(ReaderEngineErrorCode.BLOCKED, "章节不存在，图片代理拒绝访问"));
        Set<String> allowed = new HashSet<>();
        for (ImageObjectKey key : mediaResolver.parseKeys(chapter.getImageObjectKeys())) {
            if (key.objectKey() != null && !key.objectKey().isBlank()) allowed.add(key.objectKey());
            if (key.sourceUrl() != null && !key.sourceUrl().isBlank()) allowed.add(key.sourceUrl());
        }
        if (allowed.isEmpty()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.BLOCKED, "该章节没有图片，图片代理拒绝访问");
        }
        if (allowed.contains(url)) return;
        String tail = tail(url);
        if (!tail.isBlank() && allowed.stream().anyMatch(item -> tail.equals(tail(item)))) return;
        throw new ReaderEngineException(ReaderEngineErrorCode.BLOCKED, "图片不在当前章节白名单内");
    }

    private void assertSafe(String url) {
        try {
            ReaderSsrfGuard.assertSafe(url);
        } catch (IllegalArgumentException e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.BLOCKED, e.getMessage());
        }
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String tail(String url) {
        try {
            String path = URI.create(url).getPath();
            if (path == null || path.isBlank()) return "";
            int idx = path.lastIndexOf('/');
            return idx >= 0 ? path.substring(idx + 1) : path;
        } catch (Exception e) {
            return "";
        }
    }

    private static String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", digest[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(value.hashCode());
        }
    }
}
