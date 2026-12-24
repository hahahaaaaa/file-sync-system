package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.entity.CrawlerSiteDomain;
import com.synccloud.filesync.repository.CrawlerSiteDomainRepository;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class CrawlerBootstrapService {
    private final CrawlerSiteRepository siteRepository;
    private final CrawlerSiteDomainRepository domainRepository;

    @PostConstruct
    public void ensureDefaultSites() {
        ensureSite("uaa", "UAA 小说", "https://www.uaa.com", "uaa", """
                {"detailLinkSelector":"a[href*='/novel/intro?id=']","introSelectors":[".brief_box",".txt.ellipsis"],"tagSelector":"a[href*='tag=']"}
                """);
        ensureSite("sis001", "SIS001 小说论坛", "https://sis001.com/forum", "sis001", """
                {"allowedForumIds":["322","383","334"],"listItemSelector":"tbody[id^='normalthread_'], tbody[id^='stickthread_']","threadLinkSelector":"span[id^='thread_'] > a","contentSelector":"div[id^='postmessage_']"}
                """);
    }

    private void ensureSite(String code, String name, String baseUrl, String adapter, String options) {
        if (!siteRepository.existsById(code)) {
            CrawlerSite site = siteRepository.save(CrawlerSite.builder()
                    .code(code)
                    .name(name)
                    .baseUrl(baseUrl)
                    .adapter(adapter)
                    .enabled(true)
                    .options(options)
                    .build());
            log.info("已创建内置爬虫站点: code={}, adapter={}", code, adapter);
            ensureWebDomain(site);
        }
    }

    private void ensureWebDomain(CrawlerSite site) {
        if (domainRepository.existsBySiteCodeAndPurposeAndUrl(
                site.getCode(), CrawlerSiteDomain.Purpose.WEB, site.getBaseUrl())) {
            return;
        }
        domainRepository.save(CrawlerSiteDomain.builder()
                .siteCode(site.getCode())
                .url(site.getBaseUrl())
                .purpose(CrawlerSiteDomain.Purpose.WEB)
                .kind(CrawlerSiteDomain.Kind.PRIMARY)
                .priority(0)
                .enabled(true)
                .build());
    }
}
