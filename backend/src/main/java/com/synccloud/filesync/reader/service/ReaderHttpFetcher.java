package com.synccloud.filesync.reader.service;

import io.legado.app.help.ReaderSsrfGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * G33 公共 HTTP 取文本工具：RSS 抓取、文章正文、在线验收、调试都走它。
 * 与图片代理同一套 SSRF 基线（ReaderSsrfGuard），重定向逐跳校验，限制 5MB。
 */
@Slf4j
@Service
public class ReaderHttpFetcher {

    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    public record Fetched(String body, String finalUrl, String contentType) {
    }

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public Fetched get(String url, String referer, String cookie) {
        return get(url, referer, cookie, 0);
    }

    private Fetched get(String url, String referer, String cookie, int redirects) {
        assertSafe(url);
        try {
            URI uri = URI.create(url.trim());
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(20))
                    .GET()
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml,application/rss+xml;q=0.9,*/*;q=0.8");
            if (referer != null && !referer.isBlank()) builder.header("Referer", referer);
            if (cookie != null && !cookie.isBlank()) builder.header("Cookie", cookie);
            HttpResponse<InputStream> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            int status = response.statusCode();
            if (status >= 300 && status < 400 && redirects < 3) {
                String location = response.headers().firstValue("Location").orElse("");
                response.body().close();
                if (location.isBlank()) {
                    throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK, "重定向缺少 Location");
                }
                String next = uri.resolve(location).toString();
                return get(next, referer, cookie, redirects + 1);
            }
            if (status < 200 || status >= 300) {
                response.body().close();
                throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK, "目标返回 HTTP " + status);
            }
            String contentType = response.headers().firstValue("Content-Type").orElse("text/html");
            byte[] bytes;
            try (InputStream in = response.body()) {
                bytes = in.readNBytes((int) MAX_BYTES + 1);
            }
            if (bytes.length > MAX_BYTES) {
                throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "响应超过 5MB 上限");
            }
            return new Fetched(new String(bytes, guessCharset(contentType)), uri.toString(), contentType);
        } catch (ReaderEngineException e) {
            throw e;
        } catch (Exception e) {
            log.warn("reader 文本抓取失败 url={} err={}", url, e.getMessage());
            throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK, "抓取失败: " + e.getMessage(), e);
        }
    }

    private static java.nio.charset.Charset guessCharset(String contentType) {
        String lower = contentType.toLowerCase();
        if (lower.contains("gbk") || lower.contains("gb2312") || lower.contains("gb18030")) {
            return java.nio.charset.Charset.forName("GB18030");
        }
        return StandardCharsets.UTF_8;
    }

    private static void assertSafe(String url) {
        try {
            ReaderSsrfGuard.assertSafe(url);
        } catch (IllegalArgumentException e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.BLOCKED, e.getMessage());
        }
    }
}
