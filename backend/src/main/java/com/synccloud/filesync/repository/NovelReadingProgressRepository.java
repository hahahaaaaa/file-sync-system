package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelReadingProgress;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NovelReadingProgressRepository extends JpaRepository<NovelReadingProgress, Long> {
    Optional<NovelReadingProgress> findByUserIdAndArticleId(Long userId, Long articleId);

    List<NovelReadingProgress> findByUserIdOrderByLastReadAtDesc(Long userId, Pageable pageable);

    void deleteByUserIdAndArticleId(Long userId, Long articleId);

    List<NovelReadingProgress> findByArticleId(Long articleId);

    void deleteByArticleId(Long articleId);

    /**
     * 章号被手动重排 / 拆分后，把阅读进度里冗余的 chapter_no 同步成章节表的最新值。
     * 进度主键是 chapter_id，chapter_no 只是展示冗余，不修会让「第 N 章」显示错位。
     */
    @Modifying
    @Query(value = """
            UPDATE novel_reading_progress p
               SET chapter_no = (SELECT c.chapter_no FROM novel_chapter c WHERE c.id = p.chapter_id)
             WHERE p.article_id = :articleId
               AND EXISTS (SELECT 1 FROM novel_chapter c WHERE c.id = p.chapter_id AND c.article_id = p.article_id)
            """, nativeQuery = true)
    int syncChapterNoByArticleId(@Param("articleId") Long articleId);
}
