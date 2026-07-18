package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * EPUB 3 生成器。
 * 逐章写入 zip，不构造整本字符串，避免大书内存飙升。
 */
@Slf4j
public class EpubWriter implements AutoCloseable {

    private static final DateTimeFormatter EPUB_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
            .withZone(ZoneId.of("UTC"));

    private final ZipOutputStream zip;
    private final String title;
    private final String author;
    private final String bookUuid;
    private final List<String> tags;
    private int chapterIndex;

    public EpubWriter(OutputStream output, String title, String author, List<String> tags) {
        this.zip = new ZipOutputStream(output, StandardCharsets.UTF_8);
        this.title = title;
        this.author = author;
        this.tags = tags;
        this.bookUuid = "urn:uuid:" + UUID.randomUUID();
        this.chapterIndex = 0;
    }

    /**
     * 写入 EPUB 头部结构：mimetype, container.xml
     */
    public void writeHeader() throws IOException {
        writeMimetype();
        writeContainerXml();
    }

    /**
     * 写入一个章节及其封面（如果是第一章）。
     */
    public void writeChapter(NovelChapter chapter, String contentHtml, NovelArticle article,
                              boolean includeCover) throws IOException {
        chapterIndex++;
        String chapterId = "chapter-" + chapterIndex;
        String fileName = "OEBPS/chapters/" + chapterId + ".xhtml";
        String chapterTitle = chapter.getTitle() != null ? chapter.getTitle() : "第 " + chapter.getChapterNo() + " 章";

        byte[] html = buildChapterXhtml(chapterTitle, contentHtml, article).getBytes(StandardCharsets.UTF_8);
        writeStoredEntry(fileName, html);

        // 如果是第一章且要包含封面，写入封面图片
        if (chapterIndex == 1 && includeCover && article.getCoverBase64() != null) {
            writeCoverImage(article);
        }
    }

    /**
     * 写入 OPF 和 NAV 文件并关闭 zip。
     */
    public void finish(List<NovelChapter> chapters, boolean hasCover, NovelArticle article) throws IOException {
        writeContentOpf(chapters, hasCover, article);
        writeNavXhtml(chapters);
        writeStyleCss();
        zip.finish();
    }

    @Override
    public void close() throws Exception {
        zip.close();
    }

    // ---- private helpers ----

    private void writeMimetype() throws IOException {
        byte[] content = "application/epub+zip".getBytes(StandardCharsets.UTF_8);
        ZipEntry entry = new ZipEntry("mimetype");
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(content.length);
        entry.setCompressedSize(content.length);
        CRC32 crc = new CRC32();
        crc.update(content);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        zip.write(content);
        zip.closeEntry();
    }

    private void writeContainerXml() throws IOException {
        String xml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>""";
        writeStoredEntry("META-INF/container.xml", xml.getBytes(StandardCharsets.UTF_8));
    }

    private void writeContentOpf(List<NovelChapter> chapters, boolean hasCover, NovelArticle article) throws IOException {
        StringBuilder manifest = new StringBuilder();
        StringBuilder spine = new StringBuilder();

        manifest.append("    <item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n");
        manifest.append("    <item id=\"style\" href=\"styles/style.css\" media-type=\"text/css\"/>\n");

        if (hasCover && article.getCoverBase64() != null) {
            String coverMime = article.getCoverMimeType() != null ? article.getCoverMimeType() : "image/jpeg";
            String coverExt = coverMime.contains("png") ? "png" : coverMime.contains("webp") ? "webp" : "jpg";
            manifest.append("    <item id=\"cover-image\" href=\"images/cover." + coverExt
                    + "\" media-type=\"" + escapeXml(coverMime) + "\" properties=\"cover-image\"/>\n");
            manifest.append("    <item id=\"cover\" href=\"cover.xhtml\" media-type=\"application/xhtml+xml\"/>\n");
        }

        for (int i = 0; i < chapters.size(); i++) {
            String chId = "chapter-" + (i + 1);
            manifest.append("    <item id=\"" + chId + "\" href=\"chapters/" + chId + ".xhtml\" media-type=\"application/xhtml+xml\"/>\n");
            spine.append("    <itemref idref=\"" + chId + "\"/>\n");
        }

        String now = EPUB_DATE.format(java.time.Instant.now());
        String tagItems = tags != null && !tags.isEmpty()
                ? tags.stream().map(t -> "    <dc:subject>" + escapeXml(t) + "</dc:subject>\n")
                    .reduce("", String::concat)
                : "";

        String opf = """
                <?xml version="1.0" encoding="UTF-8"?>
                <package version="3.0" unique-identifier="book-id"
                         xmlns="http://www.idpf.org/2007/opf"
                         xmlns:dc="http://purl.org/dc/elements/1.1/">
                  <metadata>
                    <dc:identifier id="book-id">%s</dc:identifier>
                    <dc:title>%s</dc:title>
                    <dc:creator>%s</dc:creator>
                    <dc:language>zh-CN</dc:language>
                    <dc:date>%s</dc:date>
                    <dc:description>%s</dc:description>
                    <dc:publisher>%s</dc:publisher>
                %s  <meta property="dcterms:modified">%s</meta>
                  </metadata>
                  <manifest>
                %s  </manifest>
                  <spine>
                %s  </spine>
                </package>""".formatted(
                escapeXml(bookUuid),
                escapeXml(title),
                escapeXml(author != null ? author : "佚名"),
                now,
                escapeXml(article.getIntro() != null ? article.getIntro().substring(0, Math.min(200, article.getIntro().length())) : ""),
                escapeXml(article.getSiteCode()),
                tagItems,
                now,
                manifest.toString(),
                spine.toString()
        );
        writeStoredEntry("OEBPS/content.opf", opf.getBytes(StandardCharsets.UTF_8));

        // 封面 XHTML（如有封面）
        if (hasCover && article.getCoverBase64() != null) {
            String coverMime = article.getCoverMimeType() != null ? article.getCoverMimeType() : "image/jpeg";
            String coverExt = coverMime.contains("png") ? "png" : coverMime.contains("webp") ? "webp" : "jpg";
            String coverXhtml = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <!DOCTYPE html>
                    <html xmlns="http://www.w3.org/1999/xhtml">
                    <head><title>Cover</title></head>
                    <body style="margin:0;text-align:center">
                      <img src="images/cover.%s" alt="%s" style="max-width:100%%;max-height:100%%"/>
                    </body>
                    </html>""".formatted(coverExt, escapeXml(title));
            writeStoredEntry("OEBPS/cover.xhtml", coverXhtml.getBytes(StandardCharsets.UTF_8));
        }
    }

    private void writeNavXhtml(List<NovelChapter> chapters) throws IOException {
        StringBuilder toc = new StringBuilder();
        toc.append("    <h2>目录</h2>\n    <ol>\n");
        for (int i = 0; i < chapters.size(); i++) {
            String chId = "chapter-" + (i + 1);
            String chTitle = chapters.get(i).getTitle() != null
                    ? chapters.get(i).getTitle()
                    : "第 " + chapters.get(i).getChapterNo() + " 章";
            toc.append("      <li><a href=\"chapters/" + chId + ".xhtml\">" + escapeXml(chTitle) + "</a></li>\n");
        }
        toc.append("    </ol>\n");

        String nav = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE html>
                <html xmlns="http://www.w3.org/1999/xhtml"
                      xmlns:epub="http://www.idpf.org/2007/ops">
                <head><title>目录</title></head>
                <body>
                  <nav epub:type="toc">
                %s  </nav>
                </body>
                </html>""".formatted(toc.toString());
        writeStoredEntry("OEBPS/nav.xhtml", nav.getBytes(StandardCharsets.UTF_8));
    }

    private void writeStyleCss() throws IOException {
        String css = """
                body { font-family: serif; line-height: 1.8; margin: 1em 1.5em; }
                h2 { text-align: center; margin: 1.5em 0 0.5em; }
                p { text-indent: 2em; margin: 0.3em 0; }
                """;
        writeStoredEntry("OEBPS/styles/style.css", css.getBytes(StandardCharsets.UTF_8));
    }

    private void writeCoverImage(NovelArticle article) throws IOException {
        String base64 = article.getCoverBase64();
        if (base64 == null) return;
        String pureBase64 = base64;
        if (base64.startsWith("data:")) {
            int commaIdx = base64.indexOf(',');
            if (commaIdx > 0) pureBase64 = base64.substring(commaIdx + 1);
        }
        byte[] imageBytes = Base64.getDecoder().decode(pureBase64);
        String mime = article.getCoverMimeType() != null ? article.getCoverMimeType() : "image/jpeg";
        String ext = mime.contains("png") ? "png" : mime.contains("webp") ? "webp" : "jpg";
        writeStoredEntry("OEBPS/images/cover." + ext, imageBytes);
    }

    private String buildChapterXhtml(String chapterTitle, String contentHtml, NovelArticle article) {
        String bodyContent;
        if (contentHtml != null && !contentHtml.isBlank()) {
            bodyContent = contentHtml;
        } else {
            String text = article.getContentText();
            bodyContent = text != null ? "<pre>" + escapeXml(text) + "</pre>" : "";
        }
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE html>
                <html xmlns="http://www.w3.org/1999/xhtml">
                <head><title>%s</title><link rel="stylesheet" href="../styles/style.css" type="text/css"/></head>
                <body>
                  <h2>%s</h2>
                  %s
                </body>
                </html>""".formatted(escapeXml(chapterTitle), escapeXml(chapterTitle), bodyContent);
    }

    private void writeStoredEntry(String path, byte[] data) throws IOException {
        ZipEntry entry = new ZipEntry(path);
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(data.length);
        entry.setCompressedSize(data.length);
        CRC32 crc = new CRC32();
        crc.update(data);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        zip.write(data);
        zip.closeEntry();
    }

    private static String escapeXml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
