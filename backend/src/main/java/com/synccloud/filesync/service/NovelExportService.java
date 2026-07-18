package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.dto.NovelExportRequest;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelExportJob;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelExportJobRepository;
import lombok.RequiredArgsConstructor;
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
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
@RequiredArgsConstructor
public class NovelExportService {
    private final NovelExportJobRepository exportJobRepository;
    private final NovelArticleService articleService;
    private final ObjectMapper crawlerObjectMapper;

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
            Path output = writeExport(job.getId(), request.getArticleIds(), format);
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

    private Path writeExport(Long jobId, List<Long> articleIds, NovelExportJob.Format format) throws Exception {
        Path outputRoot = Path.of(exportDirectory, String.valueOf(jobId));
        Files.createDirectories(outputRoot);
        List<NovelArticle> articles = articleService.findAllByIds(articleIds);
        if (articles.isEmpty()) {
            throw new BusinessException("没有可导出的小说");
        }

        if (format == NovelExportJob.Format.EPUB) {
            return writeEpub(jobId, articleIds);
        }

        String extension = extensionFor(format);
        if (articles.size() == 1) {
            NovelArticle article = articles.get(0);
            Path output = outputRoot.resolve(safeFileName(article.getTitle()) + "." + extension);
            Files.writeString(output, renderArticle(article, format), StandardCharsets.UTF_8);
            return output;
        }

        Path output = outputRoot.resolve("小说导出.zip");
        Set<String> usedFileNames = new LinkedHashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(output), StandardCharsets.UTF_8)) {
            for (NovelArticle article : articles) {
                ZipEntry entry = new ZipEntry(uniqueFileName(safeFileName(article.getTitle()), extension, usedFileNames));
                zip.putNextEntry(entry);
                zip.write(renderArticle(article, format).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return output;
    }

    private String renderArticle(NovelArticle article, NovelExportJob.Format format) throws IOException {
        return switch (format) {
            case TXT -> renderTxt(article);
            case MARKDOWN -> renderMarkdown(article);
            case HTML -> renderHtml(article);
            case JSON -> crawlerObjectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(article);
            case EPUB -> throw new BusinessException("EPUB 格式请使用 writeEpub 方法");
        };
    }

    private Path writeEpub(Long jobId, List<Long> articleIds) throws Exception {
        Path outputRoot = Path.of(exportDirectory, String.valueOf(jobId));
        Files.createDirectories(outputRoot);
        List<NovelArticle> articles = articleService.findAllByIds(articleIds);
        if (articles.isEmpty()) {
            throw new BusinessException("没有可导出的小说");
        }

        if (articles.size() == 1) {
            NovelArticle article = articles.get(0);
            Path output = outputRoot.resolve(safeFileName(article.getTitle()) + ".epub");
            try (var os = Files.newOutputStream(output)) {
                renderSingleEpub(article, os);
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
                renderSingleEpub(article, zip);
                zip.closeEntry();
            }
        }
        return output;
    }

    private void renderSingleEpub(NovelArticle article, OutputStream output) throws Exception {
        List<com.synccloud.filesync.entity.NovelChapter> chapters =
                articleService.getChaptersForExport(article.getId());
        List<String> tags = articleService.getTags(article.getId());
        EpubWriter writer = new EpubWriter(output, article.getTitle(),
                article.getAuthor() != null ? article.getAuthor() : "佚名", tags);
        writer.writeHeader();
        boolean hasCover = article.getCoverBase64() != null;
        for (int i = 0; i < chapters.size(); i++) {
            com.synccloud.filesync.entity.NovelChapter chapter = chapters.get(i);
            writer.writeChapter(chapter, chapter.getContentHtml(), article, hasCover && i == 0);
        }
        writer.finish(chapters, hasCover, article);
    }

    private String renderTxt(NovelArticle article) {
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
                safe(articleService.readContentText(article)),
                "\n"
        );
    }

    private String renderMarkdown(NovelArticle article) {
        String markdown = articleService.readContentMarkdown(article);
        if (markdown == null || markdown.isBlank()) {
            markdown = articleService.readContentText(article);
        }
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

    private String renderHtml(NovelArticle article) {
        String html = articleService.readContentHtml(article);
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
                html == null || html.isBlank()
                        ? "<pre>" + escape(articleService.readContentText(article)) + "</pre>"
                        : html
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
