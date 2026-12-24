package com.synccloud.filesync.reader.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * G32/G35/G37: backend 调用 Go worker 独立接口 POST /internal/browser/fetch。
 * profile 由全局 reader_engine_config 读取；接口不传代理、不改写 Profile 代理，
 * 出口代理沿用所选在线 Profile 的当前代理，日志标注「生效代理 + 来源：浏览器会话」。
 */
@Slf4j
@Service
public class BrowserFallbackClient {

    public record RenderResult(String html, String effectiveProxy, String proxySource) {
    }

    private final RestTemplate restTemplate;
    private final ReaderEngineConfigService configService;
    private final String endpoint;

    public BrowserFallbackClient(RestTemplateBuilder builder,
                                 @Value("${crawler.read-api.worker-url:http://novel-crawler-worker:8099}") String workerUrl,
                                 ReaderEngineConfigService configService) {
        this.restTemplate = builder.setConnectTimeout(Duration.ofSeconds(3))
                .setReadTimeout(Duration.ofSeconds(45)).build();
        this.endpoint = workerUrl.replaceAll("/+$", "") + "/internal/browser/fetch";
        this.configService = configService;
    }

    public RenderResult render(String url, String cookie) {
        String profileId = configService.get().getBrowserProfileId();
        if (profileId == null || profileId.isBlank()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.PROFILE_UNAVAILABLE,
                    "当前无在线会话，请到 站点设置 → 浏览器会话 启动一个");
        }
        Map<String, Object> body = new HashMap<>();
        body.put("url", url);
        body.put("cookie", cookie == null ? "" : cookie);
        body.put("timeout", 30);
        body.put("profile", profileId);
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> result = restTemplate.postForObject(endpoint, body, Map.class);
            if (result == null || !Boolean.TRUE.equals(result.get("ok"))) {
                Object error = result == null ? "PROFILE_UNAVAILABLE" : result.get("error");
                throw mapWorkerError(String.valueOf(error));
            }
            String html = String.valueOf(result.getOrDefault("html", ""));
            String proxy = String.valueOf(result.getOrDefault("effectiveProxy", ""));
            String source = String.valueOf(result.getOrDefault("proxySource", "browser-profile"));
            log.info("浏览器回退成功 url={} 生效代理={} 来源：浏览器会话({})", url, proxy, source);
            if (html.isBlank()) {
                throw new ReaderEngineException(ReaderEngineErrorCode.BLOCKED, "浏览器渲染结果为空，请确认站点登录态");
            }
            return new RenderResult(html, proxy, source);
        } catch (ReaderEngineException e) {
            throw e;
        } catch (Exception e) {
            throw new ReaderEngineException(ReaderEngineErrorCode.NETWORK,
                    "浏览器渲染接口调用失败: " + e.getMessage(), e);
        }
    }

    private ReaderEngineException mapWorkerError(String error) {
        String code = switch (error) {
            case "PROFILE_UNAVAILABLE", "PROFILE_BUSY", "ENGINE_TIMEOUT", "BLOCKED" -> error;
            default -> ReaderEngineErrorCode.BLOCKED;
        };
        String message = switch (code) {
            case "PROFILE_UNAVAILABLE" -> "当前无在线会话，请到 站点设置 → 浏览器会话 启动一个";
            case "PROFILE_BUSY" -> "会话正被占用，稍后重试";
            case "ENGINE_TIMEOUT" -> "浏览器获取超时，请重试";
            default -> "请先到 站点设置 → 浏览器会话 完成登录";
        };
        return new ReaderEngineException(code, message);
    }
}
