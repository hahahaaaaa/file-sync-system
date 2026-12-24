package com.synccloud.filesync.service.novel;

import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.media.MediaGarbageCollectService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 手动删除没有等价保留章，不能把书签或来源 ID 转给其他正文。 */
@Service
@RequiredArgsConstructor
public class ChapterDeleteService {
    private final NovelArticleRepository articles;
    private final NovelWordCountService words;
    private final NamedParameterJdbcTemplate sql;
    private final MediaGarbageCollectService mediaCleanup;

    private record Position(long id, int number, String hash, String sourceId) {}

    @Transactional
    public int deleteSelected(Long articleId, List<Long> chapterIds) {
        if (chapterIds == null || chapterIds.isEmpty()
                || chapterIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new BusinessException("请选择要删除的章节");
        }
        articles.lockArticle(articleId).orElseThrow(() -> new BusinessException("小说不存在"));
        var ids = Set.copyOf(chapterIds);
        var params = Map.of("book", articleId, "ids", ids);
        var rows = sql.query("""
                SELECT id, chapter_no, content_hash, source_id FROM novel_chapter
                WHERE article_id=:book AND merged_into_id IS NULL ORDER BY sequence_no, id FOR UPDATE
                """, params, (rs, i) -> new Position(rs.getLong(1), rs.getInt(2), rs.getString(3), rs.getString(4)));
        List<Position> remaining = new ArrayList<>();
        Map<Long, Integer> positions = new HashMap<>();
        for (Position row : rows) {
            if (ids.contains(row.id())) positions.put(row.id(), remaining.size());
            else remaining.add(row);
        }
        if (positions.size() != ids.size()) throw new BusinessException("目录已变化或章节不属于本书，请刷新后重试");

        var jdbc = sql.getJdbcTemplate();
        // 拆分合集的原帖锚定首个子章，删除首章时改指同一原帖的下一子章。
        for (Long parent : sql.queryForList("""
                SELECT id FROM novel_chapter WHERE article_id=:book AND merged_into_id IN (:ids)
                """, params, Long.class)) {
            String prefix = "split:" + parent + ":";
            Position replacement = remaining.stream()
                    .filter(p -> p.sourceId() != null && p.sourceId().startsWith(prefix)).findFirst()
                    .orElseThrow(() -> new BusinessException("所选章节仍被合集原帖或历史合并记录引用，请保留关联章节"));
            jdbc.update("UPDATE novel_chapter SET merged_into_id=? WHERE id=?", replacement.id(), parent);
        }
        if (remaining.isEmpty()) {
            sql.update("DELETE FROM novel_reading_progress WHERE article_id=:book AND chapter_id IN (:ids)", params);
        } else {
            for (Long id : sql.queryForList("""
                    SELECT DISTINCT chapter_id FROM novel_reading_progress
                    WHERE article_id=:book AND chapter_id IN (:ids)
                    """, params, Long.class)) {
                Position target = remaining.get(Math.min(positions.get(id), remaining.size() - 1));
                jdbc.update("""
                        UPDATE novel_reading_progress SET chapter_id=?, chapter_no=?, content_hash=?,
                            paragraph_index=0, paragraph_offset=0, progress_percent=0, finished_at=NULL,
                            updated_at=CURRENT_TIMESTAMP WHERE article_id=? AND chapter_id=?
                        """, target.id(), target.number(), target.hash(), articleId, id);
            }
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM information_schema.tables
                WHERE lower(table_name)='novel_bookmark' AND table_schema=current_schema)
                """, Boolean.class))) {
            sql.update("DELETE FROM novel_bookmark WHERE article_id=:book AND chapter_id IN (:ids)", params);
        }
        sql.update("UPDATE novel_crawl_history SET chapter_id=NULL WHERE chapter_id IN (:ids)", params);
        mediaCleanup.deletingChapters(articleId, ids);
        sql.update("DELETE FROM novel_content_segment WHERE chapter_id IN (:ids)", params);
        sql.update("DELETE FROM novel_chapter_source WHERE chapter_id IN (:ids)", params);
        int deleted = sql.update("""
                DELETE FROM novel_chapter WHERE article_id=:book AND id IN (:ids) AND merged_into_id IS NULL
                """, params);
        if (deleted != ids.size()) throw new BusinessException("目录已变化，请刷新后重试");
        var updates = new ArrayList<Object[]>();
        for (int i = 0; i < remaining.size(); i++) {
            updates.add(new Object[]{i + 1, remaining.get(i).id(), i + 1});
        }
        if (!updates.isEmpty()) jdbc.batchUpdate(
                "UPDATE novel_chapter SET sequence_no=? WHERE id=? AND (sequence_no IS NULL OR sequence_no<>?)", updates);
        words.recalc(articleId);
        return deleted;
    }
}
