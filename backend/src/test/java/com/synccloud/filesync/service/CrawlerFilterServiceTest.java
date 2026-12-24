package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.FileFilterList;
import com.synccloud.filesync.repository.FileFilterListRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 采集全局黑白名单：复用 file_filter_list（scope=CRAWL），所有采集任务共用一份。
 */
@ExtendWith(MockitoExtension.class)
class CrawlerFilterServiceTest {

    @Mock
    private FileFilterListRepository filterListRepository;

    @InjectMocks
    private CrawlerFilterService service;

    private FileFilterList entry(FileFilterList.ListType listType, FileFilterList.MatchType matchType, String value) {
        return FileFilterList.builder()
                .id(1L)
                .fileId(value)
                .fileName(value)
                .listType(listType)
                .scope(FileFilterList.Scope.CRAWL)
                .matchType(matchType)
                .enabled(Boolean.TRUE)
                .build();
    }

    @Test
    void forWorkerShouldSplitBlacklistAndWhitelist() {
        when(filterListRepository.findCrawlEntriesForSite("uaa")).thenReturn(List.of(
                entry(FileFilterList.ListType.BLACKLIST, FileFilterList.MatchType.ID, "1329267420749238272"),
                entry(FileFilterList.ListType.WHITELIST, FileFilterList.MatchType.TITLE, "要保留的书")));

        Map<String, Object> payload = service.forWorker("uaa");

        assertEquals("uaa", payload.get("siteCode"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> blacklist = (List<Map<String, Object>>) payload.get("blacklist");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> whitelist = (List<Map<String, Object>>) payload.get("whitelist");
        assertEquals(1, blacklist.size());
        assertEquals("1329267420749238272", blacklist.get(0).get("value"));
        assertEquals("ID", blacklist.get(0).get("matchType"));
        assertEquals(1, whitelist.size());
        assertEquals("TITLE", whitelist.get(0).get("matchType"));
    }

    @Test
    void forWorkerShouldTreatStarAsAllSites() {
        when(filterListRepository.findCrawlEntries()).thenReturn(List.of());

        Map<String, Object> payload = service.forWorker("*");

        assertEquals("*", payload.get("siteCode"));
        verify(filterListRepository, never()).findCrawlEntriesForSite(any());
    }

    @Test
    void addShouldNormalizeSiteCodeAndMatchType() {
        when(filterListRepository.existsByScopeAndListTypeAndMatchTypeAndFileId(
                FileFilterList.Scope.CRAWL, FileFilterList.ListType.BLACKLIST,
                FileFilterList.MatchType.TITLE, "五等分的雨姐")).thenReturn(false);
        when(filterListRepository.save(any(FileFilterList.class))).thenAnswer(inv -> inv.getArgument(0));

        FileFilterList saved = service.add("blacklist", "title", "  五等分的雨姐  ", null, "*", "套用书名");

        assertEquals(FileFilterList.Scope.CRAWL, saved.getScope());
        assertEquals(FileFilterList.ListType.BLACKLIST, saved.getListType());
        assertEquals(FileFilterList.MatchType.TITLE, saved.getMatchType());
        assertEquals("五等分的雨姐", saved.getFileId());
        // "*" / 空 都表示所有站点
        assertNull(saved.getSiteCode());
        assertTrue(saved.getEnabled());
    }

    @Test
    void addShouldBeIdempotentForExistingEntry() {
        FileFilterList existing = entry(FileFilterList.ListType.BLACKLIST, FileFilterList.MatchType.ID, "42");
        when(filterListRepository.existsByScopeAndListTypeAndMatchTypeAndFileId(
                FileFilterList.Scope.CRAWL, FileFilterList.ListType.BLACKLIST,
                FileFilterList.MatchType.ID, "42")).thenReturn(true);
        when(filterListRepository.findCrawlEntries()).thenReturn(List.of(existing));

        FileFilterList saved = service.add("BLACKLIST", "ID", "42", null, null, null);

        assertEquals(existing, saved);
        verify(filterListRepository, never()).save(any());
    }

    @Test
    void addShouldRejectBlankValue() {
        assertThrows(IllegalArgumentException.class,
                () -> service.add("BLACKLIST", "ID", "  ", null, null, null));
    }

    @Test
    void addShouldRejectUnknownListType() {
        assertThrows(IllegalArgumentException.class,
                () -> service.add("NOPE", "ID", "42", null, null, null));
    }

    @Test
    void deleteShouldRejectFileScopedEntry() {
        FileFilterList fileEntry = FileFilterList.builder()
                .id(9L)
                .fileId("fid")
                .listType(FileFilterList.ListType.BLACKLIST)
                .scope(FileFilterList.Scope.FILE)
                .build();
        when(filterListRepository.findById(9L)).thenReturn(Optional.of(fileEntry));

        assertThrows(IllegalArgumentException.class, () -> service.delete(9L));
        verify(filterListRepository, never()).delete(any());
    }

    @Test
    void listShouldFilterByListTypeAndKeyword() {
        when(filterListRepository.findCrawlEntries()).thenReturn(List.of(
                entry(FileFilterList.ListType.BLACKLIST, FileFilterList.MatchType.ID, "111"),
                entry(FileFilterList.ListType.WHITELIST, FileFilterList.MatchType.TITLE, "111 书")));

        List<FileFilterList> result = service.list("WHITELIST", null, "111");

        assertEquals(1, result.size());
        assertEquals(FileFilterList.ListType.WHITELIST, result.get(0).getListType());
    }
}
