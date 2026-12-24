package com.synccloud.filesync.service;

import com.synccloud.filesync.client.UaaReadWorkerClient;
import com.synccloud.filesync.dto.NovelChapterImagePayload;
import com.synccloud.filesync.dto.UaaWorkerChapterContent;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.exception.UaaReadException;
import com.synccloud.filesync.media.ImageObjectKey;
import com.synccloud.filesync.media.MediaObjectResolver;
import com.synccloud.filesync.repository.CrawlerSiteRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.service.novel.NovelWordCountService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class NovelIllustrationService {
    private final MediaObjectResolver mediaResolver;
    private final NovelChapterRepository chapterRepository;
    private final UaaChapterFetchLock chapterLock;
    private final TransactionTemplate transactionTemplate;
    private final UaaReadWorkerClient workerClient;
    private final CrawlerSiteRepository sites;
    private final NovelContentReadService reader;
    private final NovelContentWriteService writer;
    private final NovelWordCountService wordCounts;

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }

    static int markerCount(String text) {
        if (text == null) return 0;
        return (int) text.lines().map(String::strip)
                .filter(line -> "[插图]".equals(line) || "【插图】".equals(line)).count();
    }

    String storeIllustrations(NovelChapter chapter, String text, List<NovelChapterImagePayload> images) {
        if (images == null || images.isEmpty() || images.size() != markerCount(text)) return null;
        List<ImageObjectKey> keys = new java.util.ArrayList<>();
        for (NovelChapterImagePayload image : images) {
            int order = keys.size() + 1;
            if (image == null || !Integer.valueOf(order).equals(image.getOrder())) return null;
            String src = image.getSourceUrl();
            if (src == null || !(src.startsWith("https://") || src.startsWith("http://"))) return null;
            byte[] bytes = null;
            if (mediaResolver.storageEnabled() && notBlank(image.getBase64())) {
                try {
                    bytes = java.util.Base64.getDecoder().decode(image.getBase64());
                } catch (IllegalArgumentException ignored) {
                    // Keep the source URL for the reader's worker proxy.
                }
            }
            keys.add(mediaResolver.store(bytes, image.getMime(), "novel-chapter",
                    chapter.getArticleId() + "-" + chapter.getSourceId(),
                    NovelArticleService.extensionOf(image.getMime()), src, order));
        }
        return mediaResolver.writeKeys(keys);
    }

    public void restore(NovelArticle article, NovelChapter chapter, Long accountId) {
        String site = notBlank(chapter.getSourceSite()) ? chapter.getSourceSite() : article.getSiteCode();
        boolean pixiv = "pixiv".equalsIgnoreCase(site);
        if ("comic".equalsIgnoreCase(article.getContentType()) || "comic".equalsIgnoreCase(chapter.getContentType())
                || !notBlank(chapter.getSourceId()) || chapter.getMergedIntoId() != null
                || (!pixiv && !("uaa".equalsIgnoreCase(site) && "uaa".equalsIgnoreCase(article.getSiteCode())
                && notBlank(article.getSourceId())))) {
            throw new BusinessException("仅支持 UAA 和 Pixiv 小说插图");
        }
        if (!mediaResolver.parseKeys(chapter.getImageObjectKeys()).isEmpty()) return;
        String text = reader.rawChapterText(chapter);
        if (pixiv ? !hasPixivToken(text) || !chapter.getSourceId().matches("[0-9]+") : markerCount(text) == 0) {
            throw new BusinessException("章节没有可补齐的插图标记");
        }
        String token = chapterLock.tryLock(chapter.getId());
        if (token == null) throw new UaaReadException("正在补图，请稍后重试", UaaReadService.ERR_CHAPTER_FETCHING);
        try {
            var result = pixiv ? fetchPixiv(chapter, text) : fetchUaa(article, chapter, text, accountId);
            String keys = storeIllustrations(chapter, result.contentText(), result.images());
            if (keys == null || "[]".equals(keys)) throw new BusinessException("源站插图与本地占位符不匹配，已保留原章");
            transactionTemplate.executeWithoutResult(status -> {
                if (pixiv) wordCounts.lock(article.getId());
                NovelChapter current = chapterRepository.lockForReaderCache(article.getId(), chapter.getId())
                        .orElseThrow(() -> new BusinessException("章节已变动"));
                if (!chapter.getSourceId().equals(current.getSourceId())
                        || !Objects.equals(chapter.getSourceSite(), current.getSourceSite())
                        || !Objects.equals(chapter.getContentHash(), current.getContentHash())
                        || !text.equals(reader.rawChapterText(current))) {
                    throw new BusinessException("章节已变动，请刷新后重试");
                }
                if (!mediaResolver.parseKeys(current.getImageObjectKeys()).isEmpty()) return;
                current.setImageObjectKeys(keys);
                if (pixiv) replacePixivBody(current, result);
            });
        } finally {
            chapterLock.unlock(chapter.getId(), token);
        }
    }

    static boolean hasPixivToken(String text) {
        return text != null && (text.contains("[uploadedimage:") || text.contains("[pixivimage:"));
    }

    private UaaReadWorkerClient.Illustrations fetchUaa(NovelArticle article, NovelChapter chapter, String text, Long accountId) {
        UaaWorkerChapterContent content = workerClient.chapter(article.getSourceId(), chapter.getSourceId(), accountId);
        if (!chapter.getSourceId().equals(content.getChapterId())
                || (notBlank(content.getNovelId()) && !article.getSourceId().equals(content.getNovelId()))) {
            throw new BusinessException("源站章节与本地记录不匹配");
        }
        return new UaaReadWorkerClient.Illustrations(content.getChapterId(), text, text, chapter.getContentHash(), content.getImages());
    }

    private UaaReadWorkerClient.Illustrations fetchPixiv(NovelChapter chapter, String text) {
        String profile = sites.findByCodeAndDeletedAtIsNull("pixiv").map(site -> site.getProfileId())
                .filter(NovelIllustrationService::notBlank)
                .orElseThrow(() -> new BusinessException("请先在 Pixiv 站点设置中选择在线会话"));
        var result = workerClient.pixivIllustrations(chapter.getSourceId(), profile);
        if (!chapter.getSourceId().equals(result.sourceId()) || !text.equals(result.original())
                || !notBlank(result.contentHash())) {
            throw new BusinessException("Pixiv 原文与本地章节不一致，已保留原章");
        }
        return result;
    }

    private void replacePixivBody(NovelChapter chapter, UaaReadWorkerClient.Illustrations result) {
        String text = result.contentText();
        boolean split = writer.shouldSplitChapter(text, null, text);
        chapter.setContentText(split ? null : text);
        chapter.setContentMarkdown(split ? null : text);
        chapter.setContentHash(result.contentHash());
        chapter.setWordCount(writer.wordCount(text));
        chapter.setContentBytes(writer.contentBytes(text, null, text));
        if (split) {
            writer.replaceChapterSegments(chapter.getArticleId(), chapter.getId(), chapter.getTitle(), text, null, text);
        } else {
            writer.clearChapterSegments(chapter.getId());
        }
        wordCounts.recalc(chapter.getArticleId());
    }
}
