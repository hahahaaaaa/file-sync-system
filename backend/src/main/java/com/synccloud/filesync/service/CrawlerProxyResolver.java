package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerProxyRepository;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CrawlerProxyResolver {
    private final CrawlerProxyRepository proxyRepository;
    private final CrawlerSecretService secretService;

    public ResolvedProxy resolveForCreate(String siteCode, CrawlerTask.ProxyMode mode, Long proxyId) {
        if (mode == CrawlerTask.ProxyMode.NONE || mode == CrawlerTask.ProxyMode.ENV_FALLBACK) {
            return null;
        }
        CrawlerProxy proxy = switch (mode) {
            case SELECTED -> selectedProxy(siteCode, proxyId);
            case SITE_DEFAULT -> siteDefaultProxy(siteCode);
            default -> null;
        };
        return proxy == null ? null : toResolved(proxy);
    }

    public ResolvedProxy resolveForRuntime(CrawlerTask task) {
        CrawlerTask.ProxyMode mode = task.getProxyMode() == null ? CrawlerTask.ProxyMode.SITE_DEFAULT : task.getProxyMode();
        if (mode == CrawlerTask.ProxyMode.NONE || mode == CrawlerTask.ProxyMode.ENV_FALLBACK) {
            return null;
        }
        if (mode == CrawlerTask.ProxyMode.SELECTED && task.getProxyId() == null) {
            return null;
        }
        CrawlerProxy proxy = mode == CrawlerTask.ProxyMode.SELECTED
                ? selectedProxy(task.getSiteCode(), task.getProxyId())
                : siteDefaultProxy(task.getSiteCode());
        return proxy == null ? null : toResolved(proxy);
    }

    private CrawlerProxy selectedProxy(String siteCode, Long proxyId) {
        if (proxyId == null) {
            throw new BusinessException("请选择代理");
        }
        CrawlerProxy proxy = proxyRepository.findById(proxyId)
                .orElseThrow(() -> new BusinessException("代理不存在: " + proxyId));
        validateProxy(siteCode, proxy);
        return proxy;
    }

    private CrawlerProxy siteDefaultProxy(String siteCode) {
        List<CrawlerProxy> candidates = proxyRepository.findBySiteScopeInOrderByNameAsc(List.of(siteCode, "all"));
        return candidates.stream()
                .filter(proxy -> Boolean.TRUE.equals(proxy.getEnabled()))
                .sorted(Comparator.comparing((CrawlerProxy proxy) -> siteCode.equalsIgnoreCase(proxy.getSiteScope()) ? 0 : 1)
                        .thenComparing(CrawlerProxy::getName, Comparator.nullsLast(String::compareToIgnoreCase)))
                .findFirst()
                .orElse(null);
    }

    private void validateProxy(String siteCode, CrawlerProxy proxy) {
        if (!Boolean.TRUE.equals(proxy.getEnabled())) {
            throw new BusinessException("代理已禁用: " + proxy.getName());
        }
        String scope = proxy.getSiteScope() == null ? "all" : proxy.getSiteScope().trim().toLowerCase();
        if (!"all".equals(scope) && !scope.equals(siteCode)) {
            throw new BusinessException("代理站点范围不匹配: " + proxy.getName());
        }
    }

    private ResolvedProxy toResolved(CrawlerProxy proxy) {
        String password = secretService.decrypt(proxy.getEncryptedPassword());
        return ResolvedProxy.builder()
                .id(proxy.getId())
                .name(proxy.getName())
                .type(proxy.getType() == null ? CrawlerProxy.ProxyType.HTTP : proxy.getType())
                .server(proxyServer(proxy, password))
                .summary(summary(proxy))
                .build();
    }

    private String proxyServer(CrawlerProxy proxy, String password) {
        String scheme = proxy.getType() == null ? "http" : proxy.getType().name().toLowerCase();
        String auth = "";
        if (proxy.getUsername() != null && !proxy.getUsername().isBlank()) {
            auth = encode(proxy.getUsername());
            if (password != null && !password.isBlank()) {
                auth += ":" + encode(password);
            }
            auth += "@";
        }
        return scheme + "://" + auth + proxy.getHost().trim() + ":" + proxy.getPort();
    }

    private String summary(CrawlerProxy proxy) {
        String type = proxy.getType() == null ? "HTTP" : proxy.getType().name();
        return type + " " + proxy.getHost() + ":" + proxy.getPort();
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Data
    @Builder
    public static class ResolvedProxy {
        private Long id;
        private String name;
        private CrawlerProxy.ProxyType type;
        private String server;
        private String summary;
    }
}
