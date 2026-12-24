package com.synccloud.filesync.reader;

import com.synccloud.filesync.reader.dto.BookSourceAdminDTO;
import com.synccloud.filesync.reader.dto.BookSourceValidationDTO;
import com.synccloud.filesync.reader.dto.MediaAcceptanceDTO;
import com.synccloud.filesync.reader.dto.ReaderBackupReport;
import com.synccloud.filesync.reader.service.BookSourceImportService;
import com.synccloud.filesync.reader.service.BookSourceValidator;
import com.synccloud.filesync.reader.service.OnlineReadService;
import com.synccloud.filesync.reader.service.ReaderBackupService;
import com.synccloud.filesync.reader.service.ReaderExtraSourceService;
import com.synccloud.filesync.reader.service.ReaderMediaParsers;
import com.synccloud.filesync.reader.service.ReaderSourceMutationService;
import com.synccloud.filesync.reader.service.ReaderSourceValidationService;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import com.synccloud.filesync.reader.spi.PgBookSourceStore;
import com.synccloud.filesync.repository.CloudAccountRepository;
import com.synccloud.filesync.storage.StorageClientFactory;
import io.legado.app.bridge.ReaderExtraFacade;
import io.legado.app.help.ReaderSsrfGuard;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** G30/G31/G33 收尾功能的纯单元测试：不启动 Spring 容器、不访问网络与数据库。 */
class ReaderExtraFeatureTest {

    @Test
    void audioUrlShouldBeExtractedFromPlainUrlHtmlAndJson() {
        assertEquals("https://cdn.example.com/a.mp3?token=1",
                ReaderMediaParsers.extractAudioUrl("https://cdn.example.com/a.mp3?token=1"));
        assertEquals("https://cdn.example.com/voice.mp3",
                ReaderMediaParsers.extractAudioUrl("<audio src=\"https://cdn.example.com/voice.mp3\"></audio>"));
        assertEquals("https://cdn.example.com/play/123",
                ReaderMediaParsers.extractAudioUrl("{\"data\":{\"playUrl\":\"https://cdn.example.com/play/123\"}}"));
        assertTrue(ReaderMediaParsers.extractAudioUrl("这是一段普通的小说正文") == null);
        assertTrue(ReaderMediaParsers.isPlainUrl("https://example.com/chapter/1"));
        assertFalse(ReaderMediaParsers.isPlainUrl("第一章 正文"));
    }

    @Test
    void imageUrlsShouldBeExtractedFromHtmlAndPlainLines() {
        String html = "<p><img data-src=\"https://img.example.com/1.jpg\"></p>"
                + "<p><img src=\"https://img.example.com/2.webp\"></p>";
        List<String> images = ReaderMediaParsers.extractImageUrls(html);
        assertEquals(2, images.size());
        assertTrue(images.contains("https://img.example.com/1.jpg"));
        assertTrue(images.contains("https://img.example.com/2.webp"));

        List<String> lines = ReaderMediaParsers.extractImageUrls(
                "https://img.example.com/a.png\nhttps://img.example.com/b.jpg\nhttps://img.example.com/a.png");
        assertEquals(2, lines.size());
        assertTrue(ReaderMediaParsers.stripHtml(html).isBlank() || ReaderMediaParsers.stripHtml(html).length() < 20);
    }

    @Test
    void ssrfGuardShouldBlockInternalAndNonHttpUrls() {
        assertThrows(IllegalArgumentException.class,
                () -> ReaderSsrfGuard.assertSafe("http://127.0.0.1/admin"));
        assertThrows(IllegalArgumentException.class,
                () -> ReaderSsrfGuard.assertSafe("http://192.168.1.6/private.jpg"));
        assertThrows(IllegalArgumentException.class,
                () -> ReaderSsrfGuard.assertSafe("file:///etc/passwd"));
        assertThrows(IllegalArgumentException.class,
                () -> ReaderSsrfGuard.assertSafe("https://user:pass@example.com/a.png"));
        assertTrue(ReaderExtraFacade.hasCustomRssRule("{\"ruleArticles\":\"@css:.item\"}"));
        assertFalse(ReaderExtraFacade.hasCustomRssRule("{\"sourceUrl\":\"https://example.com/rss\"}"));
        assertFalse(ReaderExtraFacade.hasCustomRssRule(null));
    }

    @Test
    void kernelRssFacadeShouldParseStandardFeed() {
        String xml = "<?xml version=\"1.0\"?><rss version=\"2.0\"><channel>"
                + "<item><title>News A</title><link>https://example.com/a</link>"
                + "<description>desc A</description></item></channel></rss>";
        String json = ReaderExtraFacade.rssArticles(null, "https://example.com/rss", xml, null);
        assertTrue(json.contains("articles"));
        assertTrue(json.contains("News A"));
    }

    @Test
    void backupShouldAcceptNewAndLegacyFormats() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        BookSourceImportService importer = mock(BookSourceImportService.class);
        com.synccloud.filesync.service.CrawlerRuleService rules =
                mock(com.synccloud.filesync.service.CrawlerRuleService.class);
        when(rules.listRules(anyString())).thenReturn(List.of());
        when(importer.importJson(anyString()))
                .thenReturn(new BookSourceImportService.ImportReport(2, 2, 0, 0, 0, List.of()));

        var planner = new com.synccloud.filesync.backup.BackupRestorePlanner(
                jdbc, importer, rules, new com.fasterxml.jackson.databind.ObjectMapper());
        ReaderBackupService backup = new ReaderBackupService(
                jdbc,
                mock(StorageClientFactory.class),
                mock(com.synccloud.filesync.backup.BackupAccountResolver.class),
                new com.synccloud.filesync.backup.BackupPathPolicy(),
                mock(com.synccloud.filesync.backup.BackupRetentionService.class),
                planner,
                rules,
                mock(com.synccloud.filesync.repository.BackupRecordRepository.class));

        ReaderBackupReport.Restore legacy = backup.restore(
                "[{\"bookSourceUrl\":\"https://a.example.com\"},{\"bookSourceUrl\":\"https://b.example.com\"}]");
        assertEquals("legacy-array", legacy.format());
        assertEquals(2, legacy.bookSources());

        ReaderBackupReport.Restore current = backup.restore("{\"format\":\"fss-reader-backup\",\"version\":2,"
                + "\"bookSources\":[{\"bookSourceUrl\":\"https://a.example.com\"}],"
                + "\"rssSources\":[{\"sourceUrl\":\"https://rss.example.com/feed\"}],"
                + "\"shelf\":[{\"bookUrl\":\"https://a.example.com/book/1\",\"bookSourceId\":1}],"
                + "\"engineConfig\":{\"browserProfileId\":\"profile-1\"}}");
        assertEquals(ReaderBackupService.FORMAT, current.format());
        assertTrue(current.engineConfig());
        assertTrue(current.rssSources() >= 0);
        // v2 包没有 crawlerRules：该类跳过并给出 warning，不影响其它类别恢复
        assertTrue(backup.restore("{\"format\":\"fss-reader-backup\",\"version\":2,"
                + "\"bookSources\":[]}").crawlerRules() == 0);
        assertThrows(RuntimeException.class, () -> backup.restore("{\"nothing\":1}"));
    }

    @Test
    void mediaAcceptanceShouldUseP6Targets() {
        BookSourceStore store = mock(BookSourceStore.class);
        PgBookSourceStore mapper = mock(PgBookSourceStore.class);
        BookSourceImportService importer = mock(BookSourceImportService.class);
        OnlineReadService online = mock(OnlineReadService.class);
        when(store.listAll()).thenReturn(List.of(
                BookSourceRecord.builder().id(1L).name("音频源A").bookSourceType("audio")
                        .searchUrl("https://a.example.com/search").ruleContent("@audio@src")
                        .ruleJson("{\"ruleContent\":\"@audio@src\"}").build(),
                BookSourceRecord.builder().id(2L).name("音频源B").bookSourceType("audio")
                        .ruleContent("").ruleJson("{}").build(),
                BookSourceRecord.builder().id(3L).name("图片源A").bookSourceType("image")
                        .searchUrl("https://i.example.com/search").ruleContent("@img@src")
                        .ruleJson("{\"ruleContent\":\"@img@src\"}").build()));
        ReaderExtraSourceService service = new ReaderExtraSourceService(store, mapper, importer, online,
                mock(com.synccloud.filesync.reader.service.ReaderHttpFetcher.class));

        MediaAcceptanceDTO.Report audio = service.acceptance("audio", false);
        assertEquals(2, audio.total());
        assertEquals(15, audio.target());
        assertEquals(1, audio.staticPass());
        assertFalse(audio.onlineChecked());

        MediaAcceptanceDTO.Report image = service.acceptance("image", false);
        assertEquals(1, image.total());
        assertEquals(4, image.target());
        assertEquals(1, image.staticPass());
    }

    @Test
    void staticValidationShouldFindMissingRulesAndBrokenJson() {
        List<BookSourceValidationDTO.Check> good = BookSourceValidator.check(completeSource());
        assertTrue(BookSourceValidator.allOk(good));

        BookSourceRecord bad = BookSourceRecord.builder()
                .id(2L).bookSourceUrl("ftp://invalid.example.com").name("")
                .bookSourceType("unknown").searchUrl(null).ruleSearch(null)
                .ruleToc(null).ruleContent(null)
                .header("{\"User-Agent\":").ruleJson("{oops").build();
        List<BookSourceValidationDTO.Check> checks = BookSourceValidator.check(bad);
        assertFalse(BookSourceValidator.allOk(checks));
        assertTrue(checks.stream().anyMatch(c -> "书源地址".equals(c.stage()) && !c.ok()));
        assertTrue(checks.stream().anyMatch(c -> "搜索规则".equals(c.stage()) && !c.ok()));
        assertTrue(checks.stream().anyMatch(c -> "目录规则".equals(c.stage()) && !c.ok()));
        assertTrue(checks.stream().anyMatch(c -> "正文规则".equals(c.stage()) && !c.ok()));
        assertTrue(checks.stream().anyMatch(c -> "规则 JSON".equals(c.stage()) && !c.ok()));
        assertTrue(checks.stream().anyMatch(c -> "请求头".equals(c.stage()) && !c.ok()));
        assertTrue(checks.stream().anyMatch(c -> "书源类型".equals(c.stage()) && !c.ok()));
        assertFalse(BookSourceValidator.allOk(BookSourceValidator.check(null)));
    }

    @Test
    void validationReportShouldWriteBackStatuses() {
        BookSourceStore store = mock(BookSourceStore.class);
        OnlineReadService online = mock(OnlineReadService.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        BookSourceRecord good = completeSource();
        BookSourceRecord bad = BookSourceRecord.builder()
                .id(2L).bookSourceUrl("https://b.example.com").name("坏源")
                .bookSourceType("text").ruleJson("{\"bookSourceUrl\":\"https://b.example.com\"}")
                .build();
        when(store.findById(1L)).thenReturn(Optional.of(good));
        when(store.findById(2L)).thenReturn(Optional.of(bad));
        ReaderSourceValidationService service = new ReaderSourceValidationService(store, online, jdbc);
        try {
            BookSourceValidationDTO.ValidateRequest request = new BookSourceValidationDTO.ValidateRequest();
            request.setIds(List.of(1L, 2L));
            request.setOnline(false);
            BookSourceValidationDTO.Report report = service.validate(request);
            assertEquals(2, report.total());
            assertEquals(1, report.passed());
            assertEquals(1, report.failed());
            assertFalse(report.online());
            assertTrue(report.items().stream().anyMatch(i -> !i.ok()
                    && i.message().contains("搜索入口")));
        } finally {
            service.shutdown();
        }
    }

    @Test
    void groupNormalizationAndAggregationShouldHandleUngrouped() {
        assertEquals("小说", BookSourceImportService.normalizeGroup("  小说  "));
        assertNull(BookSourceImportService.normalizeGroup("   "));
        assertNull(BookSourceImportService.normalizeGroup(null));
        assertEquals(128, BookSourceImportService.normalizeGroup("x".repeat(200)).length());

        BookSourceStore store = mock(BookSourceStore.class);
        when(store.listAll()).thenReturn(List.of(
                // 单一开关口径：enabled 是事实来源，enabledForReader 只是兼容镜像
                BookSourceRecord.builder().id(1L).bookSourceGroup("小说")
                        .enabled(true).enabledForReader(true).status("OK").build(),
                BookSourceRecord.builder().id(2L).bookSourceGroup("小说")
                        .enabled(false).enabledForReader(false).status("ERROR").build(),
                BookSourceRecord.builder().id(3L).bookSourceGroup(null)
                        .enabled(false).enabledForReader(false).status("IMPORTED").build()));
        ReaderSourceMutationService service = new ReaderSourceMutationService(
                store, mock(JdbcTemplate.class));
        List<BookSourceAdminDTO.Group> groups = service.groups();
        assertEquals(2, groups.size());
        assertEquals("小说", groups.get(0).name());
        assertEquals(2, groups.get(0).total());
        assertEquals(1, groups.get(0).enabledForReader());
        assertEquals(1, groups.get(0).errorCount());
        assertEquals(BookSourceValidationDTO.UNGROUPED, groups.get(1).name());
        assertEquals("未分组", groups.get(1).label());
        assertEquals(1, groups.get(1).total());
    }

    @Test
    void groupDetachShouldKeepSourcesAndReferenceCheckShouldProtectThem() {
        assertNull(ReaderSourceMutationService.referenceSkipReason(0, 0));
        assertTrue(ReaderSourceMutationService.referenceSkipReason(2, 0).contains("书架记录"));
        assertTrue(ReaderSourceMutationService.referenceSkipReason(0, 3).contains("小说引用"));

        BookSourceStore store = mock(BookSourceStore.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(store.listAll()).thenReturn(List.of(
                BookSourceRecord.builder().id(1L).bookSourceGroup("小说").build(),
                BookSourceRecord.builder().id(2L).bookSourceGroup("小说").build(),
                BookSourceRecord.builder().id(3L).bookSourceGroup("网页源").build()));
        ReaderSourceMutationService service = new ReaderSourceMutationService(store, jdbc);
        BookSourceAdminDTO.GroupDeleteRequest request = new BookSourceAdminDTO.GroupDeleteRequest();
        request.setNames(List.of("小说"));
        request.setMode("detach");
        BookSourceAdminDTO.GroupDeleteReport report = service.deleteGroups(request);
        assertEquals("detach", report.mode());
        assertEquals(2, report.matched());
        assertEquals(2, report.detached());
        assertEquals(0, report.deleted());
        assertTrue(report.note().contains("书源保留"));
    }

    private static BookSourceRecord completeSource() {
        return BookSourceRecord.builder()
                .id(1L).bookSourceUrl("https://a.example.com").name("完整书源")
                .bookSourceGroup("小说").bookSourceType("text")
                .searchUrl("https://a.example.com/search?q={{key}}")
                .ruleSearch("{\"list\":\"@css:.item\"}")
                .ruleBookInfo("{\"name\":\"@css:.title@text\"}")
                .ruleToc("{\"list\":\"@css:.chap\"}")
                .ruleContent("{\"content\":\"@css:#content@html\"}")
                .header("{\"User-Agent\":\"Mozilla/5.0\"}")
                .ruleJson("{\"bookSourceUrl\":\"https://a.example.com\",\"ruleContent\":\"{}\"}")
                .build();
    }

}
