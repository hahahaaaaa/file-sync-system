package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.media.MediaGarbageCollectService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/** 在同一事务中迁移引用并物理删除，调用方已锁定作品并复核正文。 */
@Service
@RequiredArgsConstructor
public class ChapterPurgeService {
    private final JdbcTemplate jdbc;
    private final MediaGarbageCollectService mediaCleanup;

    @Transactional
    public int purge(Long articleId, Map<Long, Long> keepByDup, boolean explicitlyConfirmed) {
        if (keepByDup.isEmpty()) return 0;
        mediaCleanup.deletingChapters(articleId, keepByDup.keySet());
        boolean bookmarks = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regclass('novel_bookmark') IS NOT NULL", Boolean.class));
        var sources = jdbc.queryForList("""
                SELECT site_code, source_id FROM novel_article WHERE id = ?
                UNION SELECT site_code, source_id FROM novel_article_source WHERE article_id = ?
                """, articleId, articleId);
        for (var pair : keepByDup.entrySet()) {
            Long dup = pair.getKey();
            Long keep = pair.getValue();
            if (keepByDup.containsKey(keep)) throw new BusinessException("删除目标不能同时作为保留章");
            var row = jdbc.queryForMap("""
                    SELECT d.source_site, d.source_id, k.chapter_no, k.content_hash
                    FROM novel_chapter d JOIN novel_chapter k ON k.article_id = d.article_id
                    WHERE d.article_id = ? AND d.id = ? AND k.id = ?
                      AND d.merged_into_id IS NULL AND k.merged_into_id IS NULL FOR UPDATE
                    """, articleId, dup, keep);
            jdbc.update("UPDATE novel_chapter_source SET chapter_id = ? WHERE chapter_id = ?", keep, dup);
            String site = (String) row.get("source_site");
            String chapter = (String) row.get("source_id");
            if (site != null && chapter != null && !chapter.isBlank() && !chapter.startsWith("split:")) {
                var books = sources.stream().filter(s -> site.equals(s.get("site_code")))
                        .map(s -> (String) s.get("source_id")).filter(id -> id != null && !id.isBlank()).toList();
                // 手动确认的章节对已复核正文，来源不明时只迁移已有映射，不猜测所属作品。
                if (!explicitlyConfirmed && (books.size() > 1 ||
                        (books.isEmpty() && ("pixiv".equals(site) || "uaa".equals(site))))) {
                    throw new BusinessException("无法唯一定位章节所属来源，已取消删除");
                }
                if (books.size() == 1) {
                    int linked = jdbc.update("""
                            INSERT INTO novel_chapter_source(site_code, source_id, chapter_source_id, chapter_id)
                            VALUES (?, ?, ?, ?) ON CONFLICT (site_code, source_id, chapter_source_id)
                            DO UPDATE SET chapter_id = excluded.chapter_id
                            WHERE novel_chapter_source.chapter_id = excluded.chapter_id
                            """, site, books.get(0), chapter, keep);
                    if (linked != 1) throw new BusinessException("章节来源已绑定到其他章节，已取消删除");
                }
            }
            if (bookmarks) jdbc.update("UPDATE novel_bookmark SET chapter_id = ? WHERE chapter_id = ?", keep, dup);
            jdbc.update("UPDATE novel_reading_progress SET chapter_id = ?, chapter_no = ?, content_hash = ? WHERE chapter_id = ?",
                    keep, row.get("chapter_no"), row.get("content_hash"), dup);
            jdbc.update("UPDATE novel_crawl_history SET chapter_id = ? WHERE chapter_id = ?", keep, dup);
            jdbc.update("UPDATE novel_chapter SET merged_into_id = ? WHERE merged_into_id = ? AND article_id = ?", keep, dup, articleId);
            jdbc.update("DELETE FROM novel_content_segment WHERE chapter_id = ?", dup);
            if (jdbc.update("DELETE FROM novel_chapter WHERE id = ? AND article_id = ?", dup, articleId) != 1) {
                throw new BusinessException("章节已变更，请重新检测");
            }
        }
        return keepByDup.size();
    }
}
