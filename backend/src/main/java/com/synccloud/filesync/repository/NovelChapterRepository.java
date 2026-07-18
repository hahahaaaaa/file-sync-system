package com.synccloud.filesync.repository;

import com.synccloud.filesync.dto.NovelChapterSummaryDTO;
import com.synccloud.filesync.entity.NovelChapter;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NovelChapterRepository extends JpaRepository<NovelChapter, Long> {
    List<NovelChapter> findByArticleIdOrderByChapterNoAsc(Long articleId);

    Optional<NovelChapter> findByArticleIdAndSourceId(Long articleId, String sourceId);

    int countByArticleId(Long articleId);

    @Query("""
            SELECT new com.synccloud.filesync.dto.NovelChapterSummaryDTO(
                c.id,
                c.articleId,
                c.sourceId,
                c.chapterNo,
                c.title,
                c.contentHash,
                c.sourceUrl
            )
            FROM NovelChapter c
            WHERE c.articleId = :articleId
            ORDER BY c.chapterNo ASC
            """)
    List<NovelChapterSummaryDTO> findSummariesByArticleIdOrderByChapterNoAsc(@Param("articleId") Long articleId);

    @Query("""
            SELECT new com.synccloud.filesync.dto.NovelChapterSummaryDTO(
                c.id,
                c.articleId,
                c.sourceId,
                c.chapterNo,
                c.title,
                c.contentHash,
                c.sourceUrl
            )
            FROM NovelChapter c
            WHERE c.articleId = :articleId
            ORDER BY c.chapterNo ASC
            """)
    Page<NovelChapterSummaryDTO> findSummariesByArticleIdOrderByChapterNoAsc(@Param("articleId") Long articleId, Pageable pageable);

    @Query("""
            SELECT new com.synccloud.filesync.dto.NovelChapterSummaryDTO(
                c.id,
                c.articleId,
                c.sourceId,
                c.chapterNo,
                c.title,
                c.contentHash,
                c.sourceUrl
            )
            FROM NovelChapter c
            WHERE c.articleId IN :articleIds
              AND NOT EXISTS (
                    SELECT 1
                    FROM NovelChapter newer
                    WHERE newer.articleId = c.articleId
                      AND (
                            newer.chapterNo > c.chapterNo
                         OR (newer.chapterNo = c.chapterNo AND newer.id > c.id)
                      )
              )
            """)
    List<NovelChapterSummaryDTO> findLatestSummariesByArticleIdIn(@Param("articleIds") List<Long> articleIds);
}
