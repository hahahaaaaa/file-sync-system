package com.synccloud.filesync.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 在线阅读（无任务）的代理来源（§A7.5）。
 *
 * <p>在线阅读与在线搜索没有任务，因此走「站点代理 &gt; 直连」：站点在页面「设置 → 站点代理」
 * 配了代理才用，没配就是真直连（不再按 crawler_proxy.site_scope 兜底），
 * 由后端解析后随内部请求下发（{@code uaa} 站点用于 UAA 在线阅读，{@code rule} 站点用于书源引擎）。
 * 密码只出现在内部请求体里，日志与任务记录只用 summary。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerReadProxyProvider {
    /** 书源引擎伪站点 code（V9 创建；未安装书源引擎时该站点不存在，按直连处理）。 */
    public static final String RULE_SITE = "rule";
    /** UAA 在线阅读站点 code。 */
    public static final String UAA_SITE = "uaa";

    private final CrawlerProxyResolver proxyResolver;

    /**
     * 图片下载的站点归属：**按小说/章节所属站点**决定代理，不看图片域名。
     *
     * <p>pixiv 小说的封面/插图无论落在哪个图床域名，都走 pixiv 站点的代理；
     * 只有调用方确实不知道归属时才退回书源伪站点 {@code rule}，避免维护一张域名清单。</p>
     *
     * @param siteCode 调用方已知的归属站点（小说/章节的 site_code），可为空
     */
    public static String imageSiteCode(String siteCode) {
        return (siteCode == null || siteCode.isBlank()) ? RULE_SITE : siteCode;
    }

    /** 下发字段：proxy（可能含认证信息，仅内部通道）、proxySource、proxySummary（可入日志）。 */
    public record ReadProxy(String server, String source, String summary) {
    }

    public ReadProxy resolve(String siteCode) {
        CrawlerProxyResolver.ResolvedProxy proxy = proxyResolver.resolveForSiteCode(siteCode);
        if (proxy == null) {
            return null;
        }
        return new ReadProxy(proxy.getServer(),
                proxy.getSource() == null ? "SITE" : proxy.getSource().name(),
                proxy.getSummary());
    }

    /**
     * 写入内部请求体的字段；直连时只写 {@code proxySource=DIRECT}，不写 proxy。
     */
    public Map<String, Object> requestFields(String siteCode) {
        ReadProxy proxy = resolve(siteCode);
        Map<String, Object> fields = new LinkedHashMap<>();
        if (proxy == null) {
            fields.put("proxySource", "DIRECT");
            return fields;
        }
        fields.put("proxy", proxy.server());
        fields.put("proxySource", proxy.source());
        fields.put("proxySummary", proxy.summary());
        log.debug("在线阅读代理 site={} source={} proxy={}", siteCode, proxy.source(), proxy.summary());
        return fields;
    }
}
