package com.synccloud.filesync.service.novel;

import java.util.List;
import java.util.Locale;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 文章字数派生值（需求 #9）。
 *
 * <p>历史问题：worker 逐章保存时带的 {@code wordCount} 来自「首章快照」，
 * 后端 {@code resolveWordCount} 优先取它，于是文章字数永远停在第一章；
 * 合并时又把两个来源的重复章节一起求和。现在统一由章节表聚合，禁止外部上报。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NovelWordCountService {

    private final NovelChapterRepository chapterRepository;
    private final NovelArticleRepository articleRepository;

    public void lock(Long articleId) {
        articleRepository.lockArticle(articleId).orElseThrow();
    }

    public record Difference(long articleId, Long before, long after) {}

    @Transactional(readOnly = true)
    public List<Difference> differences(String site, long afterId, int limit) {
        String filter = site == null ? "" : site.trim().toLowerCase(Locale.ROOT);
        return chapterRepository.findWordCountDifferences(filter, Math.max(0, afterId),
                Math.max(1, Math.min(limit, 500))).stream()
                .map(row -> new Difference(((Number) row[0]).longValue(),
                        row[1] == null ? null : ((Number) row[1]).longValue(),
                        ((Number) row[2]).longValue())).toList();
    }

    /** 重算并落库；返回重算后的字数。 */
    @Transactional(propagation = Propagation.REQUIRED)
    public long recalc(Long articleId) {
        var article = articleRepository.lockArticle(articleId).orElseThrow();
        long sum = chapterRepository.sumReadyWordCount(articleId);
        if (!java.util.Objects.equals(article.getWordCount(), sum)) {
            log.debug("文章字数重算 article={} {} -> {}", articleId, article.getWordCount(), sum);
            article.setWordCount(sum);
        }
        return sum;
    }
}
