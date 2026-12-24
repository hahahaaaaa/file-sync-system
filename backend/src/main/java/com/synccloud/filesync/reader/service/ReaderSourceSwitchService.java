package com.synccloud.filesync.reader.service;

import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.reader.dto.ChapterRef;
import com.synccloud.filesync.reader.dto.SearchItem;
import com.synccloud.filesync.reader.spi.BookSourceRecord;
import com.synccloud.filesync.reader.spi.BookSourceStore;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * §4.2 换源弹层的后端能力（浏览器端）。
 *
 * 候选：在已启用 reader 引擎的书源里并发搜同书，8s 预算内返回部分结果，慢源不阻塞。
 * 切换：更新 novel_article 的 source_id / source_url，按新目录序号对齐章节 source_url，
 * 清空已缓存正文并置 PENDING（下次点开章节按新书源按需抓取）；章节行与阅读进度保留。
 * 桌面端另有一套 /crawler/online/* 换源链路，按职责分区互不影响（A3）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReaderSourceSwitchService {

    /** 候选书源结果。matched=false 表示搜索超时/失败，仍可作为手动切换的候选。 */
    public record Candidate(Long bookSourceId, String bookSourceName, String bookSourceType,
                            String bookUrl, String name, String author, String latestChapter,
                            Integer chapterCount, Long respondTimeMs, boolean matched,
                            boolean current, String error) {
    }

    public record ApplyResult(Long articleId, Long bookSourceId, String bookSourceUrl,
                              String bookUrl, int updatedChapters, boolean tocRefreshed,
                              String message) {
    }

    private static final int MAX_SOURCES = 8;
    private static final long SOURCE_BUDGET_MS = 8000L;

    private final BookSourceStore store;
    private final OnlineReadService onlineReadService;
    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final TransactionTemplate transactionTemplate;
    private final ExecutorService pool = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "reader-source-switch");
        thread.setDaemon(false);
        return thread;
    });

    public List<Candidate> candidates(String keyword, Long articleId) {
        String key = keyword == null ? "" : keyword.trim();
        if (key.isBlank()) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "请提供书名关键字");
        }
        String currentOrigin = articleId == null ? null
                : articleRepository.findById(articleId).map(NovelArticle::getSourceId).orElse(null);
        List<BookSourceRecord> sources = store.listAll().stream()
                .filter(record -> Boolean.TRUE.equals(record.getEnabled()))
                .limit(MAX_SOURCES)
                .toList();

        List<Future<Candidate>> futures = new ArrayList<>();
        for (BookSourceRecord source : sources) {
            final String origin = currentOrigin;
            futures.add(pool.submit(() -> probe(source, key, origin)));
        }

        List<Candidate> result = new ArrayList<>();
        for (int i = 0; i < futures.size(); i++) {
            BookSourceRecord source = sources.get(i);
            final String origin = currentOrigin;
            try {
                result.add(futures.get(i).get(SOURCE_BUDGET_MS + 1000, TimeUnit.MILLISECONDS));
            } catch (Exception e) {
                futures.get(i).cancel(true);
                result.add(new Candidate(source.getId(), source.getName(), source.getBookSourceType(),
                        null, null, null, null, 0, SOURCE_BUDGET_MS, false,
                        origin != null && origin.equals(source.getBookSourceUrl()), "搜索超时"));
            }
        }
        return result;
    }

    private Candidate probe(BookSourceRecord source, String keyword, String currentOrigin) {
        long start = System.currentTimeMillis();
        try {
            List<SearchItem> found = onlineReadService.search(keyword, 1, source.getId());
            SearchItem first = found == null || found.isEmpty() ? null : found.get(0);
            long cost = System.currentTimeMillis() - start;
            return new Candidate(
                    source.getId(), source.getName(), source.getBookSourceType(),
                    first == null ? null : first.getBookUrl(),
                    first == null ? null : first.getName(),
                    first == null ? null : first.getAuthor(),
                    first == null ? null : first.getLatestChapterTitle(),
                    found == null ? 0 : found.size(),
                    cost, first != null,
                    currentOrigin != null && currentOrigin.equals(source.getBookSourceUrl()),
                    first == null ? "无匹配结果" : null);
        } catch (Exception e) {
            return new Candidate(source.getId(), source.getName(), source.getBookSourceType(),
                    null, null, null, null, 0, System.currentTimeMillis() - start, false,
                    currentOrigin != null && currentOrigin.equals(source.getBookSourceUrl()),
                    shorten(e.getMessage()));
        }
    }

    public ApplyResult apply(Long articleId, Long bookSourceId, String bookUrl) {
        BookSourceRecord source = store.findById(bookSourceId).orElseThrow(() ->
                new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "书源不存在: " + bookSourceId));
        if (!Boolean.TRUE.equals(source.getEnabled())) {
            throw new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "该书源未启用，请先在书源管理里开启");
        }
        NovelArticle article = articleRepository.findById(articleId).orElseThrow(() ->
                new ReaderEngineException(ReaderEngineErrorCode.UNSUPPORTED, "小说不存在: " + articleId));
        String target = (bookUrl == null || bookUrl.isBlank())
                ? article.getSourceUrl() : bookUrl.trim();

        // 网络请求放在事务外；新目录按序号对齐现有章节，避免换源后仍用旧 URL 抓正文。
        List<ChapterRef> toc;
        boolean tocRefreshed;
        try {
            toc = onlineReadService.getChapterList(target);
            tocRefreshed = toc != null && !toc.isEmpty();
        } catch (Exception e) {
            log.warn("换源拉新目录失败 articleId={} err={}", articleId, e.getMessage());
            toc = List.of();
            tocRefreshed = false;
        }
        final List<ChapterRef> finalToc = toc == null ? List.of() : toc;
        final boolean tocReady = tocRefreshed;

        return transactionTemplate.execute(status -> {
            article.setSourceId(source.getBookSourceUrl());
            article.setSourceUrl(target);
            article.setSiteCode("rule");
            articleRepository.save(article);

            List<NovelChapter> chapters = chapterRepository.findByArticleIdOrderByChapterNoAsc(articleId);
            for (int i = 0; i < chapters.size(); i++) {
                NovelChapter chapter = chapters.get(i);
                if (i < finalToc.size() && finalToc.get(i).getUrl() != null) {
                    chapter.setSourceUrl(finalToc.get(i).getUrl());
                }
                chapter.setContentText(null);
                chapter.setContentHtml(null);
                chapter.setAudioUrl(null);
                chapter.setContentHash(null);
                chapter.setContentState("PENDING");
            }
            chapterRepository.saveAll(chapters);
            return new ApplyResult(articleId, bookSourceId, source.getBookSourceUrl(), target,
                    chapters.size(), tocReady,
                    "已切换到「" + source.getName() + "」，请刷新阅读器重新加载章节正文");
        });
    }

    private static String shorten(String value) {
        if (value == null) return "";
        return value.length() <= 120 ? value : value.substring(0, 120);
    }

    @PreDestroy
    public void shutdown() {
        pool.shutdownNow();
    }
}
