package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.CrawlerSite;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CrawlerBootstrapService {
    private final CrawlerSiteRepository siteRepository;

    @PostConstruct
    public void ensureDefaultSites() {
        if (!siteRepository.existsById("uaa")) {
            siteRepository.save(CrawlerSite.builder()
                    .code("uaa")
                    .name("UAA 小说")
                    .baseUrl("https://www.uaa.com")
                    .adapter("UaaNovelAdapter")
                    .enabled(true)
                    .selectorConfigJson("""
                            {"detailLinkSelector":"a[href*='/novel/intro?id=']","introSelectors":[".brief_box",".txt.ellipsis"],"tagSelector":"a[href*='tag=']"}
                            """)
                    .build());
        }
        if (!siteRepository.existsById("sis001")) {
            siteRepository.save(CrawlerSite.builder()
                    .code("sis001")
                    .name("SIS001 小说论坛")
                    .baseUrl("https://sis001.com/forum")
                    .adapter("Sis001ForumNovelAdapter")
                    .enabled(true)
                    .selectorConfigJson("""
                            {"allowedForumIds":["322","383","334"],"listItemSelector":"tbody[id^='normalthread_'], tbody[id^='stickthread_']","threadLinkSelector":"span[id^='thread_'] > a","contentSelector":"div[id^='postmessage_']"}
                            """)
                    .build());
        }
    }
}
