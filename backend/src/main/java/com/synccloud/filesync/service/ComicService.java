package com.synccloud.filesync.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.entity.CrawlerTask;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.dto.CrawlerTaskCreateRequest;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.media.ImageObjectKey;
import com.synccloud.filesync.media.MediaObjectResolver;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * UAA 漫画接入：复用小说库 + 图片类型，任务类型仍是 CRAWL_LIST / CRAWL_DETAIL，
 * 用 {@code content_type=comic} 区分（D3 / D10 / D11）。
 *
 * <p>图片落库口径（D13 / D18）：图片本体上传对象存储（silo），PG 只存 object key；
 * 读取两级解析（对象 / 存量 base64），不回退 CDN。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ComicService {

    private static final String SITE_CODE = "uaa";

    private final UaaReadWorkerClient workerClient;
    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final MediaObjectResolver mediaResolver;
    private final CrawlerTaskService taskService;
    private final ObjectMapper objectMapper;

    /** 发现：搜索 / 详情目录透传（分页参数强制 page + size）。 */
    public Map<String, Object> discovery(String comicId, String keyword, int page, int size, Long accountId) {
        if (comicId != null && !comicId.isBlank()) {
            Map<String, Object> catalog = workerClient.comicCatalog(comicId.trim(), accountId);
            return Map.of("type", "catalog", "data", catalog);
        }
        Map<String, Object> search = workerClient.comicSearch(keyword, page, size, accountId);
        return Map.of("type", "search", "data", search);
    }
    @Transactional
    public Map<String, Object> collect(String comicId, Long accountId) {
        return importComic(comicId, accountId, false);
    }

    @Transactional
    public Map<String, Object> saveCatalog(String comicId, Long accountId) {
        return importComic(comicId, accountId, true);
    }

    private Map<String, Object> importComic(String comicId, Long accountId, boolean catalogOnly) {
        if (comicId == null || comicId.isBlank()) {
            throw new BusinessException("请选择要采集的漫画");
        }
        Map<String, Object> catalog = workerClient.comicCatalog(comicId.trim(), accountId);
        String title = str(catalog.get("title"));
        String author = str(catalog.get("author"));
        String coverUrl = str(catalog.get("coverUrl"));
        String intro = str(catalog.get("intro"));
        if (title.isBlank()) {
            throw new BusinessException("漫画目录为空或接口未返回有效数据（code=0 不等于成功，需看 model）");
        }

        NovelArticle article = articleRepository.findBySiteCodeAndSourceId(SITE_CODE, comicId.trim())
                .orElseGet(() -> NovelArticle.builder()
                        .siteCode(SITE_CODE)
                        .sourceId(comicId.trim())
                        .fetchMode(catalogOnly ? "LAZY" : "CRAWL")
                        .contentType(CONTENT_COMIC)
                        .build());
        if (!CONTENT_COMIC.equalsIgnoreCase(article.getContentType())) {
            throw new BusinessException("该 UAA 来源 ID 已属于小说，已停止写入漫画");
        }
        article.setCatalogFetchedAt(java.time.LocalDateTime.now());
        article.setCategory(str(catalog.get("category")));
        article.setTitle(title);
        article.setAuthor(author);
        if (!coverUrl.isBlank()) article.setCoverUrl(coverUrl);
        if (!intro.isBlank()) article.setIntro(intro);
        if (article.getSourceUrl() == null || article.getSourceUrl().isBlank()) {
            article.setSourceUrl("https://www.uaa.com/comic/" + comicId.trim());
        }
        NovelArticle savedArticle = articleRepository.save(article);

        Object rawChapters = catalog.get("chapters");
        List<Map<String, Object>> chapters = new ArrayList<>();
        if (rawChapters instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> chapter = (Map<String, Object>) map;
                    chapters.add(chapter);
                }
            }
        }

        int limit = chapters.size();
        int saved = 0;
        int skipped = 0;
        int locked = 0;
        List<String> warnings = new ArrayList<>();
        for (int i = 0; i < limit; i++) {
            Map<String, Object> chapter = chapters.get(i);
            String chapterId = str(chapter.get("chapterId"));
            if (chapterId.isBlank()) continue;
            NovelChapter entity = chapterRepository.findByArticleIdAndSourceId(savedArticle.getId(), chapterId).orElse(null);
            if (entity != null && (catalogOnly || !"PENDING".equals(entity.getContentState()))) {
                skipped++;
                continue;
            }
            if (entity == null) {
                int chapterNo = intValue(chapter.get("chapterNo"), i + 1);
                entity = NovelChapter.builder()
                        .articleId(savedArticle.getId()).sourceId(chapterId).comicChapterId(chapterId)
                        .contentType(CONTENT_COMIC).chapterNo(chapterNo).sequenceNo(chapterNo)
                        .title(str(chapter.get("title")).isBlank() ? "第 " + chapterNo + " 话" : str(chapter.get("title")))
                        .contentState("PENDING").wordCount(0L).contentBytes(0L).build();
            }
            if (catalogOnly) {
                chapterRepository.save(entity);
                saved++;
                continue;
            }
            try {
                Map<String, Object> detail = workerClient.comicChapter(chapterId, accountId);
                if (Boolean.TRUE.equals(detail.get("locked"))) {
                    // 付费 / 会员话：游客态只有预览图，不当成完整内容入库
                    locked++;
                    warnings.add("第 " + str(chapter.get("title")) + " 话需要登录态，已跳过（仅 2 张预览图）");
                    continue;
                }
                List<ImageObjectKey> keys = downloadImages(savedArticle, detail, chapterId);
                if (keys.isEmpty()) {
                    warnings.add("第 " + str(chapter.get("title")) + " 话未取到图片，已跳过");
                    continue;
                }
                entity.setImageObjectKeys(mediaResolver.writeKeys(keys));
                entity.setContentState("READY");
                chapterRepository.save(entity);
                saved++;
            } catch (Exception e) {
                warnings.add("第 " + str(chapter.get("title")) + " 话采集失败: " + e.getMessage());
                log.warn("漫画话采集失败 comic={} chapter={}: {}", comicId, chapterId, e.getMessage());
            }
        }

        if (catalogOnly && saved + skipped == 0) throw new BusinessException("未获取到有效漫画目录");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("articleId", savedArticle.getId());
        result.put("comicId", comicId.trim());
        result.put("totalChapters", chapters.size());
        result.put("savedChapters", saved);
        result.put("skippedExisting", skipped);
        result.put("lockedChapters", locked);
        result.put("warnings", warnings);
        return result;
    }

    /** 调用方持有单章锁，仅在整话图片成功保存后标记为已缓存。 */
    public NovelChapter fillChapter(NovelArticle article, NovelChapter chapter, Long accountId) {
        String id = chapter.getSourceId();
        Map<String, Object> detail = workerClient.comicChapter(id, accountId);
        if (Boolean.TRUE.equals(detail.get("locked"))) {
            throw new BusinessException("当前账户没有该话的阅读权限");
        }
        List<ImageObjectKey> keys = downloadImages(article, detail, id);
        if (keys.isEmpty() || keys.size() != stringList(detail.get("images")).size()
                || keys.stream().anyMatch(key -> key.objectKey() == null)) {
            throw new BusinessException("漫画图片未完整下载，请稍后重试");
        }
        chapter.setImageObjectKeys(mediaResolver.writeKeys(keys));
        chapter.setContentState("READY");
        return chapterRepository.save(chapter);
    }

    /** 构建一个漫画采集任务（任务类型复用 CRAWL_DETAIL，不新增枚举值）。 */
    public CrawlerTask createCollectTask(String comicId, String startUrl) {
        CrawlerTaskCreateRequest request = new CrawlerTaskCreateRequest();
        request.setSiteCode(SITE_CODE);
        request.setTaskType(CrawlerTask.TaskType.CRAWL_DETAIL);
        request.setStartUrl(startUrl == null || startUrl.isBlank()
                ? "https://www.uaa.com/comic/" + comicId : startUrl);
        request.setMaxPages(1);
        request.setContentType(CONTENT_COMIC);
        request.setTaskSource("UAA_API");
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("uaaApiOnly", true);
        options.put("comicId", comicId);
        options.put("saveImages", true);
        options.put("forceRefreshExisting", true);
        request.setOptions(options);
        return taskService.createTask(request);
    }

    /** 章节图片列表：优先 image_object_keys，缺失时兼容存量内嵌 base64；不回退 CDN。 */
    public Map<String, Object> chapterImages(Long articleId, Long chapterId, String imageUrlPrefix) {
        NovelChapter chapter = chapterRepository.findById(chapterId)
                .orElseThrow(() -> new BusinessException("章节不存在: " + chapterId));
        if (!chapter.getArticleId().equals(articleId)) {
            throw new BusinessException("章节不属于该作品");
        }
        List<ImageObjectKey> keys = mediaResolver.parseKeys(chapter.getImageObjectKeys());
        List<MediaObjectResolver.ResolvedImage> images =
                mediaResolver.resolveChapterImages(keys, chapter.getContentHtml(), imageUrlPrefix);
        boolean missing = images.stream().anyMatch(MediaObjectResolver.ResolvedImage::missing);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("articleId", articleId);
        result.put("chapterId", chapterId);
        result.put("contentType", chapter.getContentType() == null ? CONTENT_COMIC : chapter.getContentType());
        result.put("images", images);
        result.put("resolver", images.isEmpty() ? ImageObjectKey.RESOLVER_MISSING : images.get(0).resolver());
        result.put("warning", missing ? "部分图片对象缺失，已显示占位（不回退 CDN）" : null);
        return result;
    }

    // ------------------------------------------------------------------ 内部

    private List<ImageObjectKey> downloadImages(NovelArticle article, Map<String, Object> detail, String chapterId) {
        List<String> images = stringList(detail.get("images"));
        List<String> originals = stringList(detail.get("originalImages"));
        // 与小说一致：登录态由 UAA 站点账户池承担，图片下载只带 Referer，不单独存 token
        String cookie = null;
        List<ImageObjectKey> keys = new ArrayList<>();
        for (int i = 0; i < images.size(); i++) {
            String url = images.get(i);
            if (url == null || url.isBlank()) continue;
            try {
                Map<String, Object> downloaded = workerClient.downloadImage(url, SITE_CODE,
                        "https://www.uaa.com/", cookie == null ? "" : cookie);
                String base64 = str(downloaded.get("base64"));
                if (base64.isBlank()) continue;
                byte[] bytes = Base64.getDecoder().decode(base64.replaceAll("\\s", ""));
                String mime = str(downloaded.get("mimeType"));
                if (mime.isBlank()) mime = "image/webp";
                String extension = extensionOf(mime, url);
                ImageObjectKey key = mediaResolver.store(bytes, mime, "comic-chapter",
                        article.getId() + "-" + chapterId, extension, url, i + 1);
                if (originals.size() > i) {
                    key = new ImageObjectKey(key.objectKey(), url, null, key.mime(), key.sizeBytes(),
                            key.sha256(), key.order(), key.resolver());
                }
                keys.add(key);
            } catch (Exception e) {
                log.warn("漫画图片下载失败 comicChapter={} index={} url={}: {}", chapterId, i + 1, url, e.getMessage());
                keys.add(new ImageObjectKey(null, url, null, null, null, null, i + 1,
                        ImageObjectKey.RESOLVER_MISSING));
            }
        }
        return keys;
    }

    private static String extensionOf(String mime, String url) {
        String lower = mime == null ? "" : mime.toLowerCase();
        if (lower.contains("webp")) return "webp";
        if (lower.contains("png")) return "png";
        if (lower.contains("gif")) return "gif";
        if (lower.contains("avif")) return "avif";
        if (lower.contains("jpeg") || lower.contains("jpg")) return "jpg";
        int dot = url == null ? -1 : url.lastIndexOf('.');
        if (dot > 0 && url.length() - dot <= 6) {
            return url.substring(dot + 1).replaceAll("[^A-Za-z0-9]", "");
        }
        return "webp";
    }

    @SuppressWarnings("unchecked")
    private List<String> stringList(Object value) {
        List<String> list = new ArrayList<>();
        if (value instanceof List<?> raw) {
            for (Object item : raw) {
                if (item != null) list.add(String.valueOf(item));
            }
        }
        return list;
    }

    private static String str(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int intValue(Object value, int fallback) {
        if (value instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (Exception e) {
            return fallback;
        }
    }

    public static final String CONTENT_COMIC = "comic";
}
