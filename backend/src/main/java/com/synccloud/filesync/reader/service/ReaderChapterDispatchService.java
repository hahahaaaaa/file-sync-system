package com.synccloud.filesync.reader.service;

import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.media.ImageObjectKey;
import com.synccloud.filesync.media.MediaObjectResolver;
import com.synccloud.filesync.reader.dto.ChapterContent;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.ReaderCacheStore;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.service.NovelContentWriteService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * G15/G22/G27: NovelArticleService.getChapter 的分派钩子。
 * 照抄 UaaReadService.fillChapter 骨架：章节锁 -> 事务外抓取 -> 短事务落库。
 * UAA / sis001 / Pixiv 分支完全不经过本类。
 *
 * G30/G31：按书源类型把正文分别落成 audio_url（音频）、content_html 原始 HTML（图片）
 * 或纯文本，音频 URL 由 ReaderMediaParsers 从详情页正文补解析。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderChapterDispatchService {

    public static final String ERR_CHAPTER_FETCHING = "UAA_CHAPTER_FETCHING";

    private final ReaderEngineOnlineReadService onlineReadService;
    private final NovelChapterRepository chapterRepository;
    private final NovelContentWriteService contentWriteService;
    private final MediaObjectResolver mediaResolver;
    private final TransactionTemplate transactionTemplate;
    private final ReaderCacheStore cache;

    public boolean supports(NovelArticle article, NovelChapter chapter) {
        return onlineReadService.supports(article) && !hasContent(chapter);
    }

    public NovelChapter fillChapter(NovelArticle article, NovelChapter chapter) {
        String lockKey = chapter.getSourceUrl() != null && !chapter.getSourceUrl().isBlank()
                ? chapter.getSourceUrl() : "chapter:" + chapter.getId();
        String token = cache.tryLock(lockKey);
        if (token == null) {
            throw new ReaderEngineException(ERR_CHAPTER_FETCHING, "正在获取该章节，请稍后重试");
        }
        try {
            NovelChapter fresh = chapterRepository.findById(chapter.getId()).orElse(chapter);
            if (hasContent(fresh)) return fresh;
            // 网络请求放在事务外，避免长时间占用数据库连接
            ChapterContent content = onlineReadService.readChapterContent(article, fresh);
            // 新入库的 rule 书 source_id 存的是书籍唯一键，不再等于书源 URL；
            // 统一走 resolveBookSource（先按 URL、再按 metadata.bookSourceId），兼容老数据。
            String bookType = onlineReadService.resolveBookSource(article)
                    .map(BookSourceRecord::getBookSourceType).orElse("text");
            String raw = content.getContent() == null ? "" : content.getContent();
            if (raw.isBlank() && !notBlank(content.getResourceUrl())) {
                throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "书源返回空正文");
            }
            // G30: 内核 BookChapter.resourceUrl 全仓无赋值，多 URL 音频源在这里补解析
            String audioUrl = notBlank(content.getResourceUrl()) ? content.getResourceUrl() : null;
            if (audioUrl == null && "audio".equalsIgnoreCase(bookType)) {
                audioUrl = ReaderMediaParsers.extractAudioUrl(raw);
            }
            final String resolvedAudio = audioUrl;
            final boolean imageMode = resolvedAudio == null && "image".equalsIgnoreCase(bookType);
            return transactionTemplate.execute(status -> {
                // 网络请求期间用户可能已经换源、编辑或合并了章节。
                var current = chapterRepository.lockForReaderCache(article.getId(), fresh.getId())
                        .orElseThrow(() -> new ReaderEngineException(ReaderEngineErrorCode.PARSE, "章节已变更"));
                if (hasContent(current)) return current;
                if (!java.util.Objects.equals(current.getSourceUrl(), fresh.getSourceUrl())) {
                    throw new ReaderEngineException(ReaderEngineErrorCode.PARSE, "章节已换源，请重试");
                }
                if (notBlank(resolvedAudio)) {
                    // G13/G30: 音频源正文写 audio_url，content_text 留空
                    current.setAudioUrl(resolvedAudio);
                    current.setContentText(null);
                } else if (imageMode) {
                    // V31 起章节不再存 content_html：图片型章节把外链图片写进 image_object_keys，
                    // 前端按 key 列表出图；正文只留纯文本用于检索。
                    String text = ReaderMediaParsers.stripHtml(raw);
                    List<String> imageUrls = ReaderMediaParsers.extractImageUrls(raw);
                    List<ImageObjectKey> keys = new ArrayList<>();
                    int order = 1;
                    for (String url : imageUrls) {
                        keys.add(new ImageObjectKey(null, url, null, null, null, null, order++,
                                ImageObjectKey.RESOLVER_SOURCE_URL));
                    }
                    current.setImageObjectKeys(mediaResolver.writeKeys(keys));
                    current.setContentText(text);
                    current.setContentHash(contentWriteService.contentHash(text));
                    current.setWordCount(contentWriteService.wordCount(text));
                } else {
                    String text = raw;
                    current.setContentText(text);
                    current.setContentHash(contentWriteService.contentHash(text));
                    current.setWordCount(contentWriteService.wordCount(text));
                }
                current.setContentState("READY");
                current.setFallback(content.getFallback());
                return chapterRepository.save(current);
            });
        } finally {
            cache.unlock(lockKey, token);
        }
    }

    private static boolean hasContent(NovelChapter chapter) {
        if (chapter == null) return false;
        // V31 起不再有 content_html：图片章节以 image_object_keys 判断是否已缓存
        return notBlank(chapter.getContentText()) || notBlank(chapter.getAudioUrl())
                || notBlank(chapter.getImageObjectKeys());
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
