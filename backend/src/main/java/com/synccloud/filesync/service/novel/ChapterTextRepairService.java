package com.synccloud.filesync.service.novel;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 存量正文 HTML 清洗（pixiv 抓取曾把 &lt;p&gt;/&lt;br&gt;/实体原样入库，字数被标签撑大）。
 *
 * <p>规则与 worker 的 {@code text.HTMLToText} 对齐：{@code <br>} → 换行、块级结束标签 → 空行、
 * 其余标签去掉、实体还原、空白归一。清洗后按「去掉空白后的字符数」重算章节字数，
 * 再按章节聚合回文章字数。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ChapterTextRepairService {

    private static final Pattern BR = Pattern.compile("(?i)<br\\s*/?>");
    private static final Pattern BLOCK_END = Pattern.compile("(?i)</(p|div|summary|h[1-6]|li|tr)>");
    private static final Pattern TAG = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\r\\f\\v]+");
    private static final Pattern LINE_SPACES = Pattern.compile(" *\\n *");
    private static final Pattern MANY_NEWLINE = Pattern.compile("\\n{3,}");

    private final JdbcTemplate jdbcTemplate;
    private final NovelWordCountService wordCountService;

    /** 扫描（可选限定某本书）并清洗；dryRun 只统计不落库。 */
    @Transactional
    public Map<String, Object> repair(Long articleId, boolean dryRun, int limit) {
        // 只清「纯文本格式标签」：含 <img> 的章节是图文/漫画正文，剥标签会把图片内容删掉
        String sql = "select id, article_id, content_text, word_count from novel_chapter "
                + "where content_text like '%<%' and content_text not ilike '%<img%'"
                + (articleId == null ? "" : " and article_id = ?")
                + " order by id limit ?";
        List<Map<String, Object>> rows = articleId == null
                ? jdbcTemplate.queryForList(sql, limit)
                : jdbcTemplate.queryForList(sql, articleId, limit);

        int changed = 0;
        long beforeChars = 0;
        long afterChars = 0;
        List<Map<String, Object>> samples = new ArrayList<>();
        Set<Long> touchedArticles = new LinkedHashSet<>();

        for (Map<String, Object> row : rows) {
            Long id = ((Number) row.get("id")).longValue();
            Long owner = ((Number) row.get("article_id")).longValue();
            String raw = row.get("content_text") == null ? "" : String.valueOf(row.get("content_text"));
            String clean = htmlToText(raw);
            long cleanCount = countWords(clean);
            long oldCount = row.get("word_count") == null ? 0 : ((Number) row.get("word_count")).longValue();
            if (clean.equals(raw) && cleanCount == oldCount) {
                continue;
            }
            changed++;
            beforeChars += oldCount;
            afterChars += cleanCount;
            touchedArticles.add(owner);
            if (samples.size() < 5) {
                Map<String, Object> sample = new LinkedHashMap<>();
                sample.put("chapterId", id);
                sample.put("articleId", owner);
                sample.put("wordCountBefore", oldCount);
                sample.put("wordCountAfter", cleanCount);
                samples.add(sample);
            }
            if (!dryRun) {
                jdbcTemplate.update("update novel_chapter set content_text = ?, word_count = ? where id = ?",
                        clean, cleanCount, id);
            }
        }

        if (!dryRun) {
            touchedArticles.forEach(wordCountService::recalc);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("dryRun", dryRun);
        result.put("scanned", rows.size());
        result.put("changed", changed);
        result.put("wordCountBefore", beforeChars);
        result.put("wordCountAfter", afterChars);
        result.put("articles", touchedArticles.size());
        result.put("samples", samples);
        log.info("正文清洗 article={} scanned={} changed={} {} -> {} words dryRun={}",
                articleId, rows.size(), changed, beforeChars, afterChars, dryRun);
        return result;
    }

    /** 与 worker text.HTMLToText 同规则。 */
    static String htmlToText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String value = BR.matcher(raw).replaceAll("\n");
        value = BLOCK_END.matcher(value).replaceAll("\n\n");
        value = TAG.matcher(value).replaceAll("");
        value = HtmlUtils.htmlUnescape(value);
        value = value.replace('\u00a0', ' ').replace('\u3000', ' ');
        value = SPACES.matcher(value).replaceAll(" ");
        value = LINE_SPACES.matcher(value).replaceAll("\n");
        value = MANY_NEWLINE.matcher(value).replaceAll("\n\n");
        return value.strip();
    }

    private static long countWords(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        return text.replaceAll("\\s+", "").length();
    }
}
