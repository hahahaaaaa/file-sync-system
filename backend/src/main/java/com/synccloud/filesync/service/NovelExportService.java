package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.synccloud.filesync.dto.NovelExportRequest;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelExportJob;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelExportJobRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Slf4j
@Service
@RequiredArgsConstructor
public class NovelExportService {
    private final NovelExportJobRepository exportJobRepository;
    private final NovelArticleService articleService;
    private final NovelCoverService coverService;
    private final ObjectMapper crawlerObjectMapper;
    private final NovelContentRuleService contentRuleService;

    @Value("${crawler.export.directory:./data/crawler/exports}")
    private String exportDirectory;

    @Transactional
    public NovelExportJob createExport(NovelExportRequest request) {
        NovelExportJob.Format format = request.getFormat() == null ? NovelExportJob.Format.MARKDOWN : request.getFormat();
        NovelExportJob job = exportJobRepository.save(NovelExportJob.builder()
                .format(format)
                .status(NovelExportJob.Status.RUNNING)
                .articleIds(request.getArticleIds().stream().map(String::valueOf).collect(Collectors.joining(",")))
                .build());
        try {
            Path output = writeExport(job.getId(), request.getArticleIds(), format, request.isApplyContentRules());
            job.setFilePath(output.toAbsolutePath().toString());
            job.setStatus(NovelExportJob.Status.SUCCESS);
            job.setFinishedAt(LocalDateTime.now());
        } catch (Exception e) {
            job.setStatus(NovelExportJob.Status.FAILED);
            job.setErrorMessage(e.getMessage());
            job.setFinishedAt(LocalDateTime.now());
        }
        return exportJobRepository.save(job);
    }

    public NovelExportJob getJob(Long id) {
        return exportJobRepository.findById(id).orElseThrow(() -> new BusinessException("导出任务不存在: " + id));
    }

    public Path getDownloadPath(Long id) {
        NovelExportJob job = getJob(id);
        if (job.getStatus() != NovelExportJob.Status.SUCCESS || job.getFilePath() == null) {
            throw new BusinessException("导出任务尚未完成");
        }
        return Path.of(job.getFilePath());
    }

    private Path writeExport(Long jobId, List<Long> articleIds, NovelExportJob.Format format, boolean applyContentRules) throws Exception {
        Path outputRoot = Path.of(exportDirectory, String.valueOf(jobId));
        Files.createDirectories(outputRoot);
        List<NovelArticle> articles = articleService.findAllByIds(articleIds);
        if (articles.isEmpty()) {
            throw new BusinessException("没有可导出的小说");
        }

        var filters = applyContentRules ? contentRuleService.exportFilters() : null;
        if (format == NovelExportJob.Format.EPUB) {
            return writeEpub(outputRoot, articles, filters);
        }

        String extension = extensionFor(format);
        if (articles.size() == 1) {
            NovelArticle article = articles.get(0);
            Path output = outputRoot.resolve(safeFileName(article.getTitle()) + "." + extension);
            Files.writeString(output, renderArticle(article, format, filters), StandardCharsets.UTF_8);
            return output;
        }

        Path output = outputRoot.resolve("小说导出.zip");
        Set<String> usedFileNames = new LinkedHashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(output), StandardCharsets.UTF_8)) {
            for (NovelArticle article : articles) {
                ZipEntry entry = new ZipEntry(uniqueFileName(safeFileName(article.getTitle()), extension, usedFileNames));
                zip.putNextEntry(entry);
                zip.write(renderArticle(article, format, filters).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return output;
    }

    private String renderArticle(NovelArticle article, NovelExportJob.Format format,
                                 Function<String, UnaryOperator<String>> filters) throws IOException {
        List<NovelChapter> chapters = filters == null ? List.of() : articleService.getChaptersForExport(article.getId());
        Function<NovelExportJob.Format, String> content = kind -> renderBody(article, chapters, kind, filters);
        return switch (format) {
            case TXT -> renderTxt(article, content.apply(format));
            case MARKDOWN -> renderMarkdown(article, content.apply(format));
            case HTML -> {
                String html = content.apply(format);
                if (html == null || html.isBlank()) html = "<pre>" + escape(content.apply(NovelExportJob.Format.TXT)) + "</pre>";
                yield renderHtml(article, html);
            }
            case JSON -> {
                var writer = crawlerObjectMapper.writerWithDefaultPrettyPrinter();
                if (filters == null) yield writer.writeValueAsString(article);
                ObjectNode copy = crawlerObjectMapper.valueToTree(article);
                copy.put("contentText", content.apply(NovelExportJob.Format.TXT));
                copy.put("contentMarkdown", content.apply(NovelExportJob.Format.MARKDOWN));
                copy.put("contentHtml", content.apply(NovelExportJob.Format.HTML));
                yield writer.writeValueAsString(copy);
            }
            case EPUB -> throw new BusinessException("EPUB 格式请使用 writeEpub 方法");
        };
    }

    private String renderBody(NovelArticle article, List<NovelChapter> chapters, NovelExportJob.Format kind,
                              Function<String, UnaryOperator<String>> filters) {
        if (chapters.isEmpty()) {
            UnaryOperator<String> filter = filters == null ? UnaryOperator.identity() : filters.apply(article.getSiteCode());
            return switch (kind) {
                case TXT -> filter.apply(articleService.readContentText(article));
                case MARKDOWN -> {
                    String markdown = articleService.readContentMarkdown(article);
                    if (markdown == null || markdown.isBlank()) markdown = articleService.readContentText(article);
                    yield filter.apply(markdown);
                }
                case HTML -> filterHtml(articleService.readContentHtml(article), filters == null ? null : filter);
                default -> throw new IllegalArgumentException(kind.name());
            };
        }
        return chapters.stream().map(chapter -> {
            var filter = chapterFilter(article, chapter, filters);
            String title = safe(chapter.getTitle());
            if (kind == NovelExportJob.Format.HTML) {
                return "<section>" + (title.isBlank() ? "" : "<h2>" + escape(title) + "</h2>")
                        + exportChapterHtml(chapter, filter) + "</section>";
            }
            boolean markdown = kind == NovelExportJob.Format.MARKDOWN;
            String text = markdown ? chapter.getContentMarkdown() : null;
            if (text == null || text.isBlank()) text = chapter.getContentText();
            String heading = title.isBlank() ? "" : (markdown ? "## " : "") + title + "\n\n";
            return heading + filter.apply(safe(text));
        }).collect(Collectors.joining("\n\n"));
    }

    private UnaryOperator<String> chapterFilter(NovelArticle article, NovelChapter chapter,
                                                Function<String, UnaryOperator<String>> filters) {
        if (filters == null) return null;
        String source = chapter.getSourceSite();
        return filters.apply(source == null || source.isBlank() ? article.getSiteCode() : source);
    }

    private String filterHtml(String html, UnaryOperator<String> filter) {
        if (filter == null || html == null || html.isBlank()) return html;
        var doc = Jsoup.parseBodyFragment(html);
        doc.outputSettings().prettyPrint(false).syntax(org.jsoup.nodes.Document.OutputSettings.Syntax.xml);
        boolean changed = false;
        for (var element : doc.body().getAllElements()) {
            if (element.closest("script,style,h1,h2,h3,h4,h5,h6") != null) continue;
            for (var node : element.textNodes()) {
                String text = node.getWholeText();
                String result = filter.apply(text);
                if (!text.equals(result)) {
                    node.text(result);
                    changed = true;
                }
            }
        }
        return changed ? doc.body().html() : html;
    }

    private Path writeEpub(Path outputRoot, List<NovelArticle> articles,
                           Function<String, UnaryOperator<String>> filters) throws Exception {
        if (articles.size() == 1) {
            NovelArticle article = articles.get(0);
            Path output = outputRoot.resolve(safeFileName(article.getTitle()) + ".epub");
            try (var os = Files.newOutputStream(output)) {
                renderSingleEpub(article, os, filters);
            }
            return output;
        }

        // 多本小说：每本为 .epub，打包成 zip
        Path output = outputRoot.resolve("小说导出_EPUB.zip");
        Set<String> usedFileNames = new LinkedHashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(output), StandardCharsets.UTF_8)) {
            for (NovelArticle article : articles) {
                String fileName = uniqueFileName(safeFileName(article.getTitle()), "epub", usedFileNames);
                ZipEntry entry = new ZipEntry(fileName);
                zip.putNextEntry(entry);
                renderSingleEpub(article, zip, filters);
                zip.closeEntry();
            }
        }
        return output;
    }

    private void renderSingleEpub(NovelArticle article, OutputStream output, Function<String, UnaryOperator<String>> filters) throws Exception {
        List<NovelChapter> chapters = articleService.getChaptersForExport(article.getId());
        if (chapters.isEmpty()) {
            chapters = List.of(NovelChapter.builder().chapterNo(1).title(article.getTitle())
                    .contentHtml(articleService.readContentHtml(article))
                    .contentText(articleService.readContentText(article)).build());
        }
        List<String> tags = articleService.getTags(article.getId());
        EpubWriter writer = new EpubWriter(output, article.getTitle(),
                article.getAuthor() != null ? article.getAuthor() : "佚名", tags);
        writer.writeHeader();
        // 封面 / 正文 HTML 可能已迁移到对象存储：这里按对象 key 取字节、按文本重建 HTML
        try {
            coverService.loadCoverForExport(article.getId())
                    .ifPresent(cover -> writer.setCover(cover.bytes(), cover.contentType()));
        } catch (Exception e) {
            log.warn("导出 EPUB 读取封面失败 articleId={}: {}", article.getId(), e.getMessage());
        }
        for (NovelChapter chapter : chapters) {
            writer.writeChapter(chapter, exportChapterHtml(chapter, chapterFilter(article, chapter, filters)));
        }
        writer.finish(chapters, article);
    }

    /** content_html 被迁移清空时，用 content_text 重建基础段落，避免 EPUB 章节空白。 */
    private String exportChapterHtml(NovelChapter chapter, UnaryOperator<String> filter) {
        String html = chapter.getContentHtml();
        if (html != null && !html.isBlank()) {
            return filterHtml(html, filter);
        }
        String text = chapter.getContentText();
        if (text == null || text.isBlank()) {
            return "";
        }
        if (filter != null) text = filter.apply(text);
        StringBuilder builder = new StringBuilder();
        for (String paragraph : text.split("\\R{2,}")) {
            String value = paragraph.trim();
            if (!value.isEmpty()) {
                builder.append("<p>").append(value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                        .append("</p>");
            }
        }
        return builder.toString();
    }

    private String renderTxt(NovelArticle article, String text) {
        return String.join("\n",
                safe(article.getTitle()),
                "",
                "来源：" + safe(article.getSiteCode()),
                "作者：" + safe(article.getAuthor()),
                "分类：" + safe(article.getCategory()),
                "标签：" + String.join(", ", articleService.getTags(article.getId())),
                "原始地址：" + safe(article.getSourceUrl()),
                "",
                "简介：",
                safe(article.getIntro()),
                "",
                safe(text),
                "\n"
        );
    }

    private String renderMarkdown(NovelArticle article, String markdown) {
        return String.join("\n",
                "# " + safe(article.getTitle()),
                "",
                "- 来源：" + safe(article.getSiteCode()),
                "- 作者：" + safe(article.getAuthor()),
                "- 分类：" + safe(article.getCategory()),
                "- 标签：" + String.join(", ", articleService.getTags(article.getId())),
                "- 原始地址：" + safe(article.getSourceUrl()),
                "",
                "## 简介",
                "",
                safe(article.getIntro()),
                "",
                "## 正文",
                "",
                safe(markdown)
        );
    }

    private String renderHtml(NovelArticle article, String html) {
        String body = """
                <article>
                  <h1>%s</h1>
                  <p>来源：%s | 作者：%s | 分类：%s | 标签：%s</p>
                  <p><a href="%s">原始地址</a></p>
                  <h2>简介</h2>
                  <p>%s</p>
                  <h2>正文</h2>
                  <div>%s</div>
                </article>
                """.formatted(
                escape(article.getTitle()),
                escape(article.getSiteCode()),
                escape(article.getAuthor()),
                escape(article.getCategory()),
                escape(String.join(", ", articleService.getTags(article.getId()))),
                escape(article.getSourceUrl()),
                escape(article.getIntro()),
                html
        );
        return "<!doctype html><html><head><meta charset=\"utf-8\"><title>"
                + escape(article.getTitle())
                + "</title></head><body>"
                + body
                + "</body></html>";
    }

    private String extensionFor(NovelExportJob.Format format) {
        return switch (format) {
            case TXT -> "txt";
            case MARKDOWN -> "md";
            case HTML -> "html";
            case JSON -> "json";
            case EPUB -> "epub";
        };
    }

    private String uniqueFileName(String baseName, String extension, Set<String> usedFileNames) {
        String fileName = baseName + "." + extension;
        if (usedFileNames.add(fileName)) {
            return fileName;
        }
        int index = 2;
        while (true) {
            String candidate = baseName + "_" + index + "." + extension;
            if (usedFileNames.add(candidate)) {
                return candidate;
            }
            index++;
        }
    }

    private String safeFileName(String value) {
        String name = safe(value)
                .replaceAll("[\\\\/:*?\"<>|]", "_")
                .replaceAll("\\s+", " ")
                .trim();
        if (name.isBlank()) {
            return "未命名小说";
        }
        return name.length() > 120 ? name.substring(0, 120).trim() : name;
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private String escape(String value) {
        return safe(value)
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
