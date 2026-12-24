package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerProxyRepository;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * 代理解析：代理地址只来自页面「代理配置」（crawler_proxy 表），是否使用只看页面上的绑定。
 *
 * <p>优先级（从高到低）：任务指定代理（SELECTED） &gt; 站点代理（crawler_site.proxy_id）
 * &gt; 直连。站点没配代理、代理被删除或被停用，一律直连；**不再**用
 * {@code crawler_proxy.site_scope} 做"兼容站点范围"兜底——那会让"在站点里取消代理"
 * 失效（一条 site_scope=all 的旧代理会继续生效）。
 * 不读取环境变量代理，也不把 CloakBrowser Profile 自带代理当来源（见 §A4.2）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerProxyResolver {
    private final CrawlerProxyRepository proxyRepository;
    private final CrawlerSiteRepository siteRepository;
    private final CrawlerSecretService secretService;

    /** 代理来源：任务 / 站点 / 直连（LEGACY_SITE 只用于读取历史快照）。 */
    public enum ProxySource {
        TASK,
        SITE,
        LEGACY_SITE,
        DIRECT
    }

    /**
     * 创建任务时解析有效代理。{@code null} 表示直连。
     */
    public ResolvedProxy resolveForCreate(CrawlerSite site, CrawlerTask.ProxyMode mode, Long taskProxyId) {
        CrawlerTask.ProxyMode effectiveMode = mode == null ? CrawlerTask.ProxyMode.SITE_DEFAULT : mode;
        String siteCode = site == null ? null : site.getCode();
        return switch (effectiveMode) {
            case NONE -> null;
            case SELECTED -> withSource(requireTaskProxy(taskProxyId, siteCode), ProxySource.TASK);
            case SITE_DEFAULT -> resolveSiteDefault(site);
        };
    }

    /**
     * 运行期解析：以页面当前配置为准。
     *
     * <p>SELECTED 用任务指定代理，被删除时抛错（不静默直连）；NONE 直连；
     * SITE_DEFAULT **每次启动都按站点当前代理重新解析**（站点没配代理就直连），
     * 不再优先使用创建时的快照——否则用户把站点代理取消后，任务仍会带着旧代理跑
     * （见 §24：任务 26 一直用 `LEGACY_SITE` 的旧代理，导致 intro 请求
     * `proxyconnect ... connection refused`）。快照字段仅用于页面展示与审计。</p>
     */
    public ResolvedProxy resolveForRuntime(CrawlerTask task) {
        CrawlerTask.ProxyMode mode = task.getProxyMode() == null ? CrawlerTask.ProxyMode.SITE_DEFAULT : task.getProxyMode();
        if (mode == CrawlerTask.ProxyMode.NONE) {
            return null;
        }
        if (mode == CrawlerTask.ProxyMode.SELECTED) {
            return withSource(requireTaskProxy(task.getProxyId(), task.getSiteCode()), ProxySource.TASK);
        }
        CrawlerSite site = siteRepository.findByCodeAndDeletedAtIsNull(task.getSiteCode()).orElse(null);
        ResolvedProxy resolved = resolveSiteDefault(site);
        String snapshot = task.getProxySummary();
        if (snapshot != null && !snapshot.isBlank()
                && (resolved == null || !snapshot.equals(resolved.getSummary()))) {
            log.info("proxy source=site (snapshot ignored) taskId={} site={} snapshot={} now={}",
                    task.getId(), task.getSiteCode(), snapshot,
                    resolved == null ? "DIRECT" : resolved.getSummary());
        }
        return resolved;
    }

    /**
     * 站点级代理（无任务场景：站点验证、在线阅读）：站点代理 &gt; 直连。
     */
    public ResolvedProxy resolveForSite(CrawlerSite site) {
        return resolveSiteDefault(site);
    }

    /** 站点 code 维度的站点代理解析：只认 crawler_site.proxy_id。 */
    public ResolvedProxy resolveForSiteCode(String siteCode) {
        CrawlerSite site = siteCode == null ? null
                : siteRepository.findByCodeAndDeletedAtIsNull(siteCode).orElse(null);
        return resolveSiteDefault(site);
    }

    /**
     * 任务代理来源：TASK / SITE / DIRECT（LEGACY_SITE 仅存在于历史快照）。代理为空时一律 DIRECT。
     */
    public ProxySource resolveSource(CrawlerTask.ProxyMode mode, ResolvedProxy proxy) {
        if (proxy == null) {
            return ProxySource.DIRECT;
        }
        return proxy.getSource() == null ? ProxySource.SITE : proxy.getSource();
    }

    private ResolvedProxy resolveSiteDefault(CrawlerSite site) {
        // 代理的唯一来源是页面「站点设置 → 站点代理」（crawler_site.proxy_id）。
        // 站点没配代理 / 代理被删被停用 = 直连，**不再**回退到 crawler_proxy.site_scope 的
        // "兼容站点范围代理"：否则用户在站点里取消代理后，一条 site_scope=all 的旧代理
        // 还会让它继续走代理（表现为"取消代理但日志里仍有 proxy"）。
        if (site == null) {
            return null;
        }
        ResolvedProxy siteProxy = optionalProxy(site.getProxyId(), site.getCode());
        return siteProxy == null ? null : withSource(siteProxy, ProxySource.SITE);
    }

    private ResolvedProxy withSource(ResolvedProxy proxy, ProxySource source) {
        proxy.setSource(source);
        return proxy;
    }

    /** SELECTED 的代理必须存在、启用、范围匹配；否则抛业务异常，绝不静默直连。 */
    private ResolvedProxy requireTaskProxy(Long proxyId, String siteCode) {
        if (proxyId == null) {
            throw new BusinessException("任务代理已删除或未选择，请重新选择代理");
        }
        CrawlerProxy proxy = proxyRepository.findById(proxyId)
                .orElseThrow(() -> new BusinessException("任务代理已删除，请重新选择代理"));
        validateProxy(siteCode, proxy);
        return toResolved(proxy);
    }

    /** 返回可用代理；不存在/禁用/范围不匹配时返回 null，由调用方决定回退或报错。 */
    public ResolvedProxy optionalProxy(Long proxyId, String siteCode) {
        if (proxyId == null) {
            return null;
        }
        CrawlerProxy proxy = proxyRepository.findById(proxyId).orElse(null);
        if (proxy == null || !Boolean.TRUE.equals(proxy.getEnabled())) {
            return null;
        }
        if (!scopeMatches(siteCode, proxy)) {
            return null;
        }
        return toResolved(proxy);
    }

    public void validateProxy(String siteCode, CrawlerProxy proxy) {
        if (!Boolean.TRUE.equals(proxy.getEnabled())) {
            throw new BusinessException("代理已禁用: " + proxy.getName());
        }
        if (!scopeMatches(siteCode, proxy)) {
            throw new BusinessException("代理站点范围不匹配: " + proxy.getName());
        }
    }

    private boolean scopeMatches(String siteCode, CrawlerProxy proxy) {
        String scope = proxy.getSiteScope() == null ? "all" : proxy.getSiteScope().trim().toLowerCase();
        if ("all".equals(scope)) {
            return true;
        }
        return siteCode != null && scope.equalsIgnoreCase(siteCode.trim());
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
        private ProxySource source;
    }
}
