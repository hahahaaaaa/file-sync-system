package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.NovelExportRequest;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelExportJob;
import com.synccloud.filesync.repository.NovelExportJobRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class NovelExportServiceTest {
    @TempDir
    Path exportDirectory;

    @Test
    void createExportShouldUseNovelTitleAsSingleFileName() throws Exception {
        NovelArticle article = article(1L, "我的/小说:第一部");
        NovelExportService service = createService(List.of(article));

        NovelExportRequest request = new NovelExportRequest();
        request.setArticleIds(List.of(1L));
        request.setFormat(NovelExportJob.Format.TXT);

        NovelExportJob job = service.createExport(request);

        Path path = Path.of(job.getFilePath());
        assertEquals("我的_小说_第一部.txt", path.getFileName().toString());
        assertTrue(Files.exists(path));
        assertTrue(Files.readString(path).contains("我的/小说:第一部"));
    }

    @Test
    void createExportShouldZipMultipleNovelsWithTitleFileNames() throws Exception {
        NovelExportService service = createService(List.of(
                article(1L, "第一本"),
                article(2L, "第一本")
        ));

        NovelExportRequest request = new NovelExportRequest();
        request.setArticleIds(List.of(1L, 2L));
        request.setFormat(NovelExportJob.Format.MARKDOWN);

        NovelExportJob job = service.createExport(request);

        Path path = Path.of(job.getFilePath());
        assertEquals("小说导出.zip", path.getFileName().toString());
        try (ZipFile zip = new ZipFile(path.toFile())) {
            assertTrue(zip.stream().anyMatch(entry -> entry.getName().equals("第一本.md")));
            assertTrue(zip.stream().anyMatch(entry -> entry.getName().equals("第一本_2.md")));
        }
    }

    @Test
    void createEpubExportShouldUsePrefilledChapterHtml() throws Exception {
        NovelArticle article = article(1L, "第一本");
        NovelChapter chapter = NovelChapter.builder()
                .id(11L)
                .articleId(1L)
                .chapterNo(1)
                .title("第一章")
                .contentHtml("<p>第一章正文</p>")
                .build();
        FakeNovelArticleService articleService = new FakeNovelArticleService(List.of(article), List.of(chapter)) {
            @Override
            public String readChapterHtml(NovelChapter chapter) {
                fail("EPUB export should use prefetched chapter HTML");
                return null;
            }
        };
        NovelExportService service = createService(articleService);

        NovelExportRequest request = new NovelExportRequest();
        request.setArticleIds(List.of(1L));
        request.setFormat(NovelExportJob.Format.EPUB);

        NovelExportJob job = service.createExport(request);

        assertEquals(NovelExportJob.Status.SUCCESS, job.getStatus());
        try (ZipFile zip = new ZipFile(Path.of(job.getFilePath()).toFile())) {
            String chapterHtml = new String(
                    zip.getInputStream(zip.getEntry("OEBPS/chapters/chapter-1.xhtml")).readAllBytes(),
                    StandardCharsets.UTF_8);
            assertTrue(chapterHtml.contains("<p>第一章正文</p>"));
        }
    }

    private final NovelCoverService covers = mock(NovelCoverService.class);
    private final CrawlerRuleService rules = mock(CrawlerRuleService.class);

    @Test
    void filtersOnlyExportedBodyAcrossFormats() throws Exception {
        NovelArticle article = article(1L, "正文标题");
        article.setContentHtml("<p title=\"正文\">正文</p>");
        NovelExportService service = createService(List.of(article));
        NovelExportRequest request = new NovelExportRequest();
        request.setArticleIds(List.of(1L));
        for (var format : NovelExportJob.Format.values()) {
            if (format == NovelExportJob.Format.EPUB) continue;
            request.setFormat(format);
            request.setApplyContentRules(true);
            var job = service.createExport(request);
            assertEquals(NovelExportJob.Status.SUCCESS, job.getStatus(), job.getErrorMessage());
            String output = Files.readString(Path.of(job.getFilePath()));
            assertTrue(output.contains("正文标题"));
            assertTrue(output.contains("已过滤"), format.name());
            if (format == NovelExportJob.Format.JSON) {
                var json = new ObjectMapper().readTree(output);
                assertEquals("已过滤", json.path("contentText").asText());
                assertEquals("已过滤", json.path("contentMarkdown").asText());
                assertEquals("<p title=\"正文\">已过滤</p>", json.path("contentHtml").asText());
            }
        }
        assertEquals("正文", article.getContentText());
        assertEquals("<p title=\"正文\">正文</p>", article.getContentHtml());
    }

    @Test
    void batchExportUsesOneSnapshotAndRespectsSite() throws Exception {
        NovelArticle other = article(2L, "其他");
        other.setSiteCode("pixiv");
        var service = createService(List.of(article(1L, "本站"), other));
        var request = new NovelExportRequest();
        request.setArticleIds(List.of(1L, 2L));
        request.setApplyContentRules(true);
        try (ZipFile zip = new ZipFile(service.createExport(request).getFilePath())) {
            assertTrue(entry(zip, "本站.md").endsWith("已过滤"));
            assertTrue(entry(zip, "其他.md").endsWith("正文"));
        }
        verify(rules).listRules("replace");
    }

    @Test
    void epubIncludesStoredCoverFirstAndNeverRestoresFilteredBody() throws Exception {
        var article = article(1L, "测试");
        var first = NovelChapter.builder().articleId(1L).chapterNo(1).title("正文标题")
                .contentHtml("<p>正文</p>").build();
        var second = NovelChapter.builder().articleId(1L).chapterNo(2).title("二").contentText("删除").build();
        var service = createService(new FakeNovelArticleService(List.of(article), List.of(first, second)));
        byte[] bytes = {1, 2, 3};
        when(covers.loadCoverForExport(1L)).thenReturn(Optional.of(new NovelCoverService.CoverPayload(bytes, "image/png")));
        var request = new NovelExportRequest();
        request.setArticleIds(List.of(1L));
        request.setFormat(NovelExportJob.Format.EPUB);
        request.setApplyContentRules(true);
        try (ZipFile zip = new ZipFile(service.createExport(request).getFilePath())) {
            String opf = entry(zip, "OEBPS/content.opf");
            assertTrue(opf.contains("properties=\"cover-image\""));
            assertTrue(opf.contains("idref=\"cover\""));
            assertTrue(opf.indexOf("idref=\"cover\"") < opf.indexOf("idref=\"chapter-1\""));
            assertTrue(entry(zip, "OEBPS/cover.xhtml").contains("images/cover.png"));
            org.junit.jupiter.api.Assertions.assertArrayEquals(bytes,
                    zip.getInputStream(zip.getEntry("OEBPS/images/cover.png")).readAllBytes());
            String html = entry(zip, "OEBPS/chapters/chapter-1.xhtml");
            assertTrue(html.contains("正文标题") && html.contains("<p>已过滤</p>"));
            String empty = entry(zip, "OEBPS/chapters/chapter-2.xhtml");
            assertTrue(!empty.contains("正文") && !empty.contains("删除"));
        }
        assertEquals("删除", second.getContentText());
    }

    private String entry(ZipFile zip, String name) throws Exception {
        return new String(zip.getInputStream(zip.getEntry(name)).readAllBytes(), StandardCharsets.UTF_8);
    }

    private NovelExportService createService(List<NovelArticle> articles) {
        return createService(new FakeNovelArticleService(articles));
    }

    private NovelExportService createService(FakeNovelArticleService articleService) {
        when(rules.listRules("replace")).thenReturn(List.of(
                Map.of("pattern", "正.", "replacement", "已过滤", "siteCode", "uaa"),
                Map.of("pattern", "删除", "replacement", "", "isRegex", false),
                Map.of("pattern", "已过滤", "replacement", "不应生效", "enabled", false)));
        ObjectMapper mapper = new ObjectMapper();
        NovelExportService service = new NovelExportService(fakeRepository(), articleService, covers, mapper,
                new NovelContentRuleService(rules, mapper));
        ReflectionTestUtils.setField(service, "exportDirectory", exportDirectory.toString());
        return service;
    }

    private NovelExportJobRepository fakeRepository() {
        AtomicLong ids = new AtomicLong(100L);
        return (NovelExportJobRepository) Proxy.newProxyInstance(
                NovelExportJobRepository.class.getClassLoader(),
                new Class<?>[]{NovelExportJobRepository.class},
                (proxy, method, args) -> {
                    if ("save".equals(method.getName()) && args != null && args.length == 1) {
                        NovelExportJob job = (NovelExportJob) args[0];
                        if (job.getId() == null) {
                            job.setId(ids.getAndIncrement());
                        }
                        return job;
                    }
                    throw new UnsupportedOperationException(method.getName());
                }
        );
    }

    private static class FakeNovelArticleService extends NovelArticleService {
        private final List<NovelArticle> articles;
        private final List<NovelChapter> chapters;

        FakeNovelArticleService(List<NovelArticle> articles) {
            this(articles, List.of());
        }

        FakeNovelArticleService(List<NovelArticle> articles, List<NovelChapter> chapters) {
            super(null, null, null, null, null, null, new ObjectMapper(), null, null, null, null, null, null, null, null, null, null, null, null, null, null);
            this.articles = articles;
            this.chapters = chapters;
        }

        @Override
        public List<NovelArticle> findAllByIds(List<Long> articleIds) {
            return articles.stream()
                    .filter(article -> articleIds.contains(article.getId()))
                    .toList();
        }

        @Override
        public List<String> getTags(Long articleId) {
            return List.of();
        }

        @Override
        public String readContentText(NovelArticle article) {
            return article.getContentText();
        }

        @Override
        public String readContentMarkdown(NovelArticle article) {
            return article.getContentMarkdown();
        }

        @Override
        public String readContentHtml(NovelArticle article) {
            return article.getContentHtml();
        }

        @Override
        public List<NovelChapter> getChaptersForExport(Long articleId) {
            return chapters.stream()
                    .filter(chapter -> articleId.equals(chapter.getArticleId()))
                    .toList();
        }
    }

    private NovelArticle article(Long id, String title) {
        NovelArticle article = new NovelArticle();
        article.setId(id);
        article.setSiteCode("uaa");
        article.setSourceId(String.valueOf(id));
        article.setSourceUrl("https://example.test/" + id);
        article.setTitle(title);
        article.setAuthor("作者");
        article.setCategory("分类");
        article.setIntro("简介");
        article.setContentText("正文");
        article.setContentMarkdown("正文");
        article.setContentHtml("<p>正文</p>");
        return article;
    }
}
