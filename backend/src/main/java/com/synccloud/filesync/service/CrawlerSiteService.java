package com.synccloud.filesync.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.CrawlerSiteRequest;
import com.synccloud.filesync.entity.CrawlerAdapter;
import com.synccloud.filesync.entity.CrawlerProxy;
import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerSiteAccount;
import com.synccloud.filesync.entity.CrawlerSiteDomain;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerAdapterRepository;
import com.synccloud.filesync.repository.CrawlerProxyRepository;
import com.synccloud.filesync.repository.CrawlerSiteAccountRepository;
import com.synccloud.filesync.repository.CrawlerSiteDomainRepository;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import com.synccloud.filesync.repository.CrawlerTaskRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerSiteService {
    private static final Pattern CODE_PATTERN = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");
    private static final Pattern PROFILE_PATTERN = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final CrawlerSiteRepository siteRepository;
    private final CrawlerSiteAccountRepository accountRepository;
    private final CrawlerSiteDomainRepository domainRepository;
    private final CrawlerAdapterRepository adapterRepository;
    private final CrawlerTaskRepository taskRepository;
    private final CrawlerProxyRepository proxyRepository;
    private final CrawlerProxyResolver proxyResolver;
    private final CrawlerSecretService secretService;
    private final ObjectMapper crawlerObjectMapper;

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (CrawlerSite site : siteRepository.findByDeletedAtIsNullOrderByCodeAsc()) {
            result.add(toView(site));
        }
        return result;
    }

    public Map<String, Object> get(String code) {
        return toView(requireActiveSite(code));
    }

    public Map<String, Object> getForWorker(String code, Boolean memberChapters) {
        CrawlerSite site = requireActiveSite(code);
        if (!Boolean.TRUE.equals(site.getEnabled())) {
            throw new BusinessException("站点已禁用: " + site.getCode());
        }
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("siteCode", site.getCode());
        view.put("adapter", site.getAdapter());
        view.put("enabled", site.getEnabled());
        view.put("profileId", site.getProfileId() == null || site.getProfileId().isBlank()
                ? null : site.getProfileId());
        view.put("options", readMap(site.getOptions()));
        Map<String, Object> domains = new LinkedHashMap<>();
        domains.put("api", domainViews(site.getCode(), CrawlerSiteDomain.Purpose.API));
        domains.put("web", domainViews(site.getCode(), CrawlerSiteDomain.Purpose.WEB));
        view.put("domains", domains);
        return view;
    }

    public CrawlerSite requireActiveSite(String code) {
        String normalized = normalizeCode(code);
        return siteRepository.findByCodeAndDeletedAtIsNull(normalized)
                .orElseThrow(() -> new BusinessException("站点不存在: " + normalized));
    }

    @Transactional
    public Map<String, Object> create(CrawlerSiteRequest request) {
        String code = normalizeCode(request.getCode());
        if (!CODE_PATTERN.matcher(code).matches()) {
            throw new BusinessException("站点 code 只能包含小写字母、数字、- 和 _，长度 1-32");
        }
        if (siteRepository.existsByCode(code)) {
            throw new BusinessException("站点 code 已存在（含历史删除）: " + code);
        }
        String adapter = normalizeAdapter(request.getAdapter());
        requireAdapter(adapter);
        String name = requireText(request.getName(), "站点名称不能为空");
        String baseUrl = requireText(request.getBaseUrl(), "站点入口地址不能为空");

        CrawlerSite site = CrawlerSite.builder()
                .code(code)
                .name(name)
                .baseUrl(trimTrailingSlash(baseUrl))
                .adapter(adapter)
                .enabled(request.getEnabled() == null || request.getEnabled())
                .options(writeOptions(request.getOptions()))
                .profileId(normalizeProfile(request.getProfileId()))
                .proxyId(requireProxyId(request.getProxyId(), code))
                .dedupePriority(normalizeDedupePriority(request.getDedupePriority()))
                .remark(trimToNull(request.getRemark()))
                .build();
        CrawlerSite saved = siteRepository.save(site);
        ensureWebDomain(saved, baseUrl);
        return toView(saved);
    }

    @Transactional
    public Map<String, Object> update(String code, CrawlerSiteRequest request) {
        CrawlerSite site = requireActiveSite(code);
        if (request.getName() != null) {
            site.setName(requireText(request.getName(), "站点名称不能为空"));
        }
        if (request.getBaseUrl() != null) {
            String baseUrl = requireText(request.getBaseUrl(), "站点入口地址不能为空");
            site.setBaseUrl(trimTrailingSlash(baseUrl));
            ensureWebDomain(site, baseUrl);
        }
        if (request.getAdapter() != null && !normalizeAdapter(request.getAdapter()).equals(site.getAdapter())) {
            throw new BusinessException("站点创建后不允许修改 adapter");
        }
        if (request.getProfileId() != null) {
            site.setProfileId(normalizeProfile(request.getProfileId()));
        }
        if (request.getRemark() != null) {
            site.setRemark(trimToNull(request.getRemark()));
        }
        if (request.getEnabled() != null) {
            site.setEnabled(request.getEnabled());
        }
        if (request.getOptions() != null) {
            site.setOptions(writeOptions(request.getOptions()));
        }
        // 站点代理：proxyId 非空则设置；clearProxy=true 清空；两个都不传保持原值（避免老客户端误清空）。
        if (request.getProxyId() != null) {
            site.setProxyId(requireProxyId(request.getProxyId(), site.getCode()));
        } else if (Boolean.TRUE.equals(request.getClearProxy())) {
            site.setProxyId(null);
        }
        if (request.getDedupePriority() != null) {
            site.setDedupePriority(normalizeDedupePriority(request.getDedupePriority()));
        }
        if (Boolean.TRUE.equals(site.getEnabled()) && "uaa".equals(site.getAdapter())) {
            requireApiDomain(site.getCode());
        }
        return toView(siteRepository.save(site));
    }

    @Transactional
    public void delete(String code) {
        CrawlerSite site = requireActiveSite(code);
        long unfinished = taskRepository.countBySiteCodeAndStatusIn(site.getCode(),
                List.of(CrawlerTask.Status.PENDING, CrawlerTask.Status.RUNNING, CrawlerTask.Status.PAUSED));
        if (unfinished > 0) {
            throw new BusinessException("站点仍有未完成任务（PENDING/RUNNING/PAUSED），请先处理");
        }
        if (taskRepository.existsBySiteCodeAndScheduleEnabledTrue(site.getCode())) {
            throw new BusinessException("站点仍有启用的定时任务，请先删除或关闭");
        }
        site.setDeletedAt(LocalDateTime.now());
        site.setEnabled(false);
        accountRepository.deleteBySiteCode(site.getCode());
        domainRepository.deleteBySiteCode(site.getCode());
        siteRepository.save(site);
        log.info("软删除站点: code={}", site.getCode());
    }

    @Transactional
    public Map<String, Object> verify(String code) {
        CrawlerSite site = requireActiveSite(code);
        List<CrawlerSiteDomain> domains = domainRepository.findBySiteCodeOrderByPurposeAscKindAscPriorityAscIdAsc(site.getCode());
        // 站点验证必须走站点实际生效的代理，否则「直连超时」会被误判成站点不可达（§A6.5）。
        CrawlerProxyResolver.ResolvedProxy proxy = proxyResolver.resolveForSite(site);
        HttpClient client = buildVerifyClient(proxy);
        int ok = 0;
        String firstError = null;
        for (CrawlerSiteDomain domain : domains) {
            if (!Boolean.TRUE.equals(domain.getEnabled())) {
                continue;
            }
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(domain.getUrl()))
                        .timeout(Duration.ofSeconds(6))
                        .header("User-Agent", "file-sync-crawler-verify/1.0")
                        .GET()
                        .build();
                HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() < 500) {
                    ok++;
                } else if (firstError == null) {
                    firstError = domain.getUrl() + " HTTP " + response.statusCode();
                }
            } catch (Exception e) {
                if (firstError == null) {
                    firstError = domain.getUrl() + " " + e.getMessage();
                }
            }
        }
        site.setLastVerifiedAt(LocalDateTime.now());
        String proxyLabel = proxy == null ? "直连验证" : "经代理 " + proxy.getSummary();
        if (ok > 0 || domains.isEmpty()) {
            site.setLastResult((domains.isEmpty() ? "未配置域名" : ok + "/" + domains.size() + " 可达") + "（" + proxyLabel + "）");
            site.setLastError(firstError);
        } else {
            site.setLastResult("全部不可达（" + proxyLabel + "）");
            site.setLastError(firstError);
        }
        siteRepository.save(site);
        Map<String, Object> view = toView(site);
        view.put("proxyUsed", proxy == null ? null : proxy.getSummary());
        view.put("proxySource", proxy == null ? CrawlerProxyResolver.ProxySource.DIRECT.name() : proxy.getSource().name());
        return view;
    }

    private HttpClient buildVerifyClient(CrawlerProxyResolver.ResolvedProxy proxy) {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4));
        if (proxy == null) {
            // 直连：必须显式置空，避免 JVM 默认读 http(s).proxyHost 系统属性。
            builder.proxy(HttpClient.Builder.NO_PROXY);
            return builder.build();
        }
        CrawlerProxy entity = proxyRepository.findById(proxy.getId()).orElse(null);
        if (entity != null && entity.getType() == CrawlerProxy.ProxyType.SOCKS5) {
            builder.proxy(java.net.ProxySelector.of(new java.net.InetSocketAddress(entity.getHost(), entity.getPort())));
            return builder.build();
        }
        if (entity != null && entity.getType() != CrawlerProxy.ProxyType.SOCKS5) {
            builder.proxy(java.net.ProxySelector.of(new java.net.InetSocketAddress(entity.getHost(), entity.getPort())));
            if (entity.getUsername() != null && !entity.getUsername().isBlank()) {
                String password = secretService.decrypt(entity.getEncryptedPassword());
                builder.authenticator(new java.net.Authenticator() {
                    @Override
                    protected java.net.PasswordAuthentication getPasswordAuthentication() {
                        return new java.net.PasswordAuthentication(entity.getUsername(),
                                password == null ? new char[0] : password.toCharArray());
                    }
                });
            }
        }
        return builder.build();
    }

    public CrawlerAdapter requireAdapter(String adapter) {
        return adapterRepository.findById(adapter)
                .orElseThrow(() -> new BusinessException("适配器未注册或 worker 未上报: " + adapter));
    }

    public List<CrawlerAdapter> listAdapters() {
        return adapterRepository.findAll();
    }

    public Map<String, Object> toView(CrawlerSite site) {
        CrawlerProxy proxy = site.getProxyId() == null ? null
                : proxyRepository.findById(site.getProxyId()).orElse(null);
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("code", site.getCode());
        view.put("name", site.getName());
        view.put("baseUrl", site.getBaseUrl());
        view.put("adapter", site.getAdapter());
        view.put("enabled", site.getEnabled());
        view.put("profileId", site.getProfileId());
        view.put("proxyId", site.getProxyId());
        view.put("proxyName", proxy == null ? null : proxy.getName());
        view.put("proxySummary", proxy == null ? null : proxySummary(proxy));
        view.put("proxyEnabled", proxy == null ? null : proxy.getEnabled());
        view.put("dedupePriority", site.getDedupePriority() == null ? 100 : site.getDedupePriority());
        view.put("remark", site.getRemark());
        view.put("options", readMap(site.getOptions()));
        view.put("lastVerifiedAt", site.getLastVerifiedAt());
        view.put("lastResult", site.getLastResult());
        view.put("lastError", site.getLastError());
        view.put("deletedAt", site.getDeletedAt());
        view.put("domainCount", domainRepository.findBySiteCodeOrderByPurposeAscKindAscPriorityAscIdAsc(site.getCode()).size());
        view.put("activeAccountCount", accountRepository.findBySiteCodeAndStatusOrderByPriorityAscIdAsc(
                site.getCode(), CrawlerSiteAccount.Status.ACTIVE).size());
        CrawlerAdapter adapter = adapterRepository.findById(site.getAdapter()).orElse(null);
        view.put("taskFormSchema", adapter == null ? Map.of() : readMap(adapter.getTaskFormSchemaJson()));
        view.put("optionsSchema", adapter == null ? Map.of() : readMap(adapter.getOptionsSchemaJson()));
        return view;
    }

    private List<Map<String, Object>> domainViews(String siteCode, CrawlerSiteDomain.Purpose purpose) {
        List<CrawlerSiteDomain> domains = domainRepository
                .findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(siteCode, purpose);
        return domains.stream()
                .sorted(Comparator
                        .comparingInt((CrawlerSiteDomain d) -> d.getKind() == CrawlerSiteDomain.Kind.PRIMARY ? 0 : 1)
                        .thenComparing(d -> d.getPriority() == null ? 100 : d.getPriority())
                        .thenComparing(d -> d.getId() == null ? 0L : d.getId()))
                .map(domain -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("url", domain.getUrl());
                    item.put("kind", domain.getKind().name());
                    item.put("priority", domain.getPriority());
                    return item;
                })
                .toList();
    }

    private void ensureWebDomain(CrawlerSite site, String baseUrl) {        String url = trimTrailingSlash(baseUrl);
        if (url.isBlank()) {
            return;
        }
        if (!domainRepository.existsBySiteCodeAndPurposeAndUrl(site.getCode(), CrawlerSiteDomain.Purpose.WEB, url)) {
            domainRepository.save(CrawlerSiteDomain.builder()
                    .siteCode(site.getCode())
                    .url(url)
                    .purpose(CrawlerSiteDomain.Purpose.WEB)
                    .kind(CrawlerSiteDomain.Kind.PRIMARY)
                    .priority(0)
                    .enabled(true)
                    .build());
        }
    }

    private void requireApiDomain(String siteCode) {
        if (domainRepository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                siteCode, CrawlerSiteDomain.Purpose.API).isEmpty()) {
            throw new BusinessException("UAA 站点至少需要一个启用的 API 域名");
        }
    }

    private String writeOptions(Object options) {
        if (options == null) {
            return "{}";
        }
        try {
            if (options instanceof String text) {
                Map<String, Object> parsed = crawlerObjectMapper.readValue(text, MAP_TYPE);
                return crawlerObjectMapper.writeValueAsString(parsed);
            }
            return crawlerObjectMapper.writeValueAsString(options);
        } catch (Exception e) {
            throw new BusinessException("站点参数不是合法 JSON: " + e.getMessage());
        }
    }

    private Map<String, Object> readMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return crawlerObjectMapper.readValue(json, MAP_TYPE);
        } catch (Exception e) {
            return Map.of();
        }
    }

    private String normalizeCode(String code) {
        return code == null ? "" : code.trim().toLowerCase();
    }

    /** 站点代理必须存在、启用，且站点范围为 all 或当前站点。 */
    private Long requireProxyId(Long proxyId, String siteCode) {
        if (proxyId == null) {
            return null;
        }
        CrawlerProxy proxy = proxyRepository.findById(proxyId)
                .orElseThrow(() -> new BusinessException("代理不存在: " + proxyId));
        proxyResolver.validateProxy(siteCode, proxy);
        return proxyId;
    }

    /** 前端只显示 host:port 摘要，不返回账号密码。 */
    private String proxySummary(CrawlerProxy proxy) {
        String type = proxy.getType() == null ? "HTTP" : proxy.getType().name();
        return type + " " + proxy.getHost() + ":" + proxy.getPort();
    }

    private Integer normalizeDedupePriority(Integer value) {        if (value == null) {
            return 100;
        }
        if (value < 0 || value > 9999) {
            throw new BusinessException("去重优先级需在 0-9999 之间");
        }
        return value;
    }

    private String normalizeAdapter(String adapter) {
        return adapter == null ? "" : adapter.trim().toLowerCase();
    }

    private String normalizeProfile(String profileId) {
        String value = trimToNull(profileId);
        if (value == null) {
            return null;
        }
        if (!PROFILE_PATTERN.matcher(value).matches()) {
            throw new BusinessException("profileId 只能包含小写字母、数字和 -，长度 1-64");
        }
        return value;
    }

    private String requireText(String value, String message) {
        String text = trimToNull(value);
        if (text == null) {
            throw new BusinessException(message);
        }
        return text;
    }

    private String trimTrailingSlash(String value) {
        String text = value == null ? "" : value.trim();
        while (text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return text;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String text = value.trim();
        return text.isEmpty() ? null : text;
    }
}
