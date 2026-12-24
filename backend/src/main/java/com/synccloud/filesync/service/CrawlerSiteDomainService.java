package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerSiteDomain;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.CrawlerSiteDomainRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.List;

@Service
@RequiredArgsConstructor
public class CrawlerSiteDomainService {
    private final CrawlerSiteDomainRepository repository;
    private final CrawlerSiteService siteService;

    public List<CrawlerSiteDomain> list(String siteCode, String purpose) {
        if (siteCode == null || siteCode.isBlank()) {
            return repository.findAll();
        }
        String normalized = siteCode.trim().toLowerCase();
        if (purpose == null || purpose.isBlank()) {
            return repository.findBySiteCodeOrderByPurposeAscKindAscPriorityAscIdAsc(normalized);
        }
        return repository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                normalized, parsePurpose(purpose));
    }

    @Transactional
    public CrawlerSiteDomain create(CrawlerSiteDomain input) {
        CrawlerSite site = siteService.requireActiveSite(input.getSiteCode());
        validateUrl(input.getUrl());
        CrawlerSiteDomain.Purpose purpose = input.getPurpose() == null
                ? CrawlerSiteDomain.Purpose.WEB : input.getPurpose();
        if (repository.existsBySiteCodeAndPurposeAndUrl(site.getCode(), purpose, trimTrailingSlash(input.getUrl()))) {
            throw new BusinessException("域名已存在: " + input.getUrl());
        }
        CrawlerSiteDomain domain = CrawlerSiteDomain.builder()
                .siteCode(site.getCode())
                .url(trimTrailingSlash(input.getUrl()))
                .purpose(purpose)
                .kind(input.getKind() == null ? CrawlerSiteDomain.Kind.BACKUP : input.getKind())
                .priority(input.getPriority() == null ? 100 : input.getPriority())
                .enabled(input.getEnabled() == null || input.getEnabled())
                .build();
        return repository.save(domain);
    }

    @Transactional
    public CrawlerSiteDomain update(Long id, CrawlerSiteDomain input) {
        CrawlerSiteDomain domain = require(id);
        if (input.getUrl() != null) {
            validateUrl(input.getUrl());
            domain.setUrl(trimTrailingSlash(input.getUrl()));
        }
        if (input.getPurpose() != null) {
            domain.setPurpose(input.getPurpose());
        }
        if (input.getKind() != null) {
            domain.setKind(input.getKind());
        }
        if (input.getPriority() != null) {
            domain.setPriority(input.getPriority());
        }
        if (input.getEnabled() != null) {
            domain.setEnabled(input.getEnabled());
        }
        return repository.save(domain);
    }

    @Transactional
    public void delete(Long id, boolean force) {
        CrawlerSiteDomain domain = require(id);
        CrawlerSite site = siteService.requireActiveSite(domain.getSiteCode());
        if ("uaa".equals(site.getAdapter())
                && domain.getPurpose() == CrawlerSiteDomain.Purpose.API
                && Boolean.TRUE.equals(domain.getEnabled())
                && Boolean.TRUE.equals(site.getEnabled())) {
            long enabledApi = repository.findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(
                    site.getCode(), CrawlerSiteDomain.Purpose.API).stream().count();
            if (enabledApi <= 1 && !force) {
                throw new BusinessException("UAA 站点至少保留一个启用 API 域名；确认强制删除请传 force=true");
            }
        }
        repository.delete(domain);
    }

    public CrawlerSiteDomain require(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new BusinessException("域名不存在: " + id));
    }

    public List<CrawlerSiteDomain> enabled(String siteCode, CrawlerSiteDomain.Purpose purpose) {
        List<CrawlerSiteDomain> domains = repository
                .findBySiteCodeAndPurposeAndEnabledTrueOrderByKindAscPriorityAscIdAsc(siteCode, purpose);
        return domains.stream()
                .sorted((a, b) -> {
                    int kindA = a.getKind() == CrawlerSiteDomain.Kind.PRIMARY ? 0 : 1;
                    int kindB = b.getKind() == CrawlerSiteDomain.Kind.PRIMARY ? 0 : 1;
                    if (kindA != kindB) {
                        return Integer.compare(kindA, kindB);
                    }
                    int priorityA = a.getPriority() == null ? 100 : a.getPriority();
                    int priorityB = b.getPriority() == null ? 100 : b.getPriority();
                    if (priorityA != priorityB) {
                        return Integer.compare(priorityA, priorityB);
                    }
                    return Long.compare(a.getId() == null ? 0 : a.getId(), b.getId() == null ? 0 : b.getId());
                })
                .toList();
    }

    private CrawlerSiteDomain.Purpose parsePurpose(String purpose) {
        try {
            return CrawlerSiteDomain.Purpose.valueOf(purpose.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new BusinessException("域名用途不合法: " + purpose);
        }
    }

    private void validateUrl(String url) {
        if (url == null || url.isBlank()) {
            throw new BusinessException("域名不能为空");
        }
        try {
            URI uri = URI.create(url.trim());
            if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
                throw new BusinessException("域名必须以 http:// 或 https:// 开头");
            }
            if (uri.getHost() == null) {
                throw new BusinessException("域名格式不合法: " + url);
            }
        } catch (IllegalArgumentException e) {
            throw new BusinessException("域名格式不合法: " + url);
        }
    }

    private String trimTrailingSlash(String value) {
        String text = value == null ? "" : value.trim();
        while (text.endsWith("/")) {
            text = text.substring(0, text.length() - 1);
        }
        return text;
    }
}
