package com.synccloud.filesync.repository;

import com.synccloud.filesync.dto.NovelArticleSummaryRowDTO;
import com.synccloud.filesync.entity.NovelArticle;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Locale;
import java.util.Optional;
import java.util.List;

@Repository
public interface NovelArticleRepository extends JpaRepository<NovelArticle, Long> {
    Optional<NovelArticle> findBySiteCodeAndSourceId(String siteCode, String sourceId);

    boolean existsBySiteCodeAndSourceId(String siteCode, String sourceId);

    @Query("SELECT DISTINCT a.sourceId FROM NovelArticle a WHERE a.siteCode = :siteCode AND a.sourceId IN :sourceIds")
    List<String> findExistingSourceIds(@Param("siteCode") String siteCode, @Param("sourceIds") List<String> sourceIds);

    List<NovelArticle> findTop200BySiteCodeAndMetadataJsonContainingOrderByLastCrawledAtDesc(String siteCode, String marker);

    default Page<NovelArticleSummaryRowDTO> searchSummaries(String keyword,
                                                            String siteCode,
                                                            String category,
                                                            String author,
                                                            String forumId,
                                                            String normalizedTag,
                                                            Boolean favorite,
                                                            Long userId,
                                                            Pageable pageable) {
        boolean keywordEnabled = keyword != null && !keyword.isBlank();
        String keywordPattern = keywordEnabled
                ? "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%"
                : "";
        return searchSummariesByPattern(
                keywordEnabled,
                keywordPattern,
                siteCode,
                category,
                author,
                forumId,
                normalizedTag,
                favorite,
                userId,
                pageable);
    }

    @Query(value = """
            SELECT new com.synccloud.filesync.dto.NovelArticleSummaryRowDTO(
                a.id,
                a.siteCode,
                a.sourceId,
                a.sourceUrl,
                a.forumId,
                a.forumName,
                a.title,
                a.author,
                a.category,
                a.intro,
                a.coverUrl,
                a.status,
                a.wordCount,
                a.firstSeenAt,
                a.lastCrawledAt
            )
            FROM NovelArticle a
            WHERE (:keywordEnabled = false OR LOWER(a.title) LIKE :keywordPattern
                OR LOWER(COALESCE(a.author, '')) LIKE :keywordPattern
                OR LOWER(COALESCE(a.category, '')) LIKE :keywordPattern
                OR LOWER(COALESCE(a.intro, '')) LIKE :keywordPattern
                OR EXISTS (
                    SELECT 1
                    FROM NovelArticleTag at, NovelTag tag
                    WHERE at.articleId = a.id
                      AND tag.id = at.tagId
                      AND LOWER(COALESCE(tag.name, '')) LIKE :keywordPattern
                ))
              AND (:siteCode IS NULL OR a.siteCode = :siteCode)
              AND (:category IS NULL OR a.category = :category)
              AND (:author IS NULL OR a.author = :author)
              AND (:forumId IS NULL OR a.forumId = :forumId)
              AND (:tag IS NULL OR EXISTS (
                    SELECT 1
                    FROM NovelArticleTag at, NovelTag tag
                    WHERE at.articleId = a.id
                      AND tag.id = at.tagId
                      AND tag.normalizedName = :tag
              ))
              AND (:favorite IS NULL OR :favorite = false OR EXISTS (
                    SELECT 1
                    FROM NovelArticleFavorite fav
                    WHERE fav.articleId = a.id
                      AND fav.userId = :userId
              ))
            ORDER BY a.lastCrawledAt DESC, a.id DESC
            """, countQuery = """
            SELECT COUNT(a.id)
            FROM NovelArticle a
            WHERE (:keywordEnabled = false OR LOWER(a.title) LIKE :keywordPattern
                OR LOWER(COALESCE(a.author, '')) LIKE :keywordPattern
                OR LOWER(COALESCE(a.category, '')) LIKE :keywordPattern
                OR LOWER(COALESCE(a.intro, '')) LIKE :keywordPattern
                OR EXISTS (
                    SELECT 1
                    FROM NovelArticleTag at, NovelTag tag
                    WHERE at.articleId = a.id
                      AND tag.id = at.tagId
                      AND LOWER(COALESCE(tag.name, '')) LIKE :keywordPattern
                ))
              AND (:siteCode IS NULL OR a.siteCode = :siteCode)
              AND (:category IS NULL OR a.category = :category)
              AND (:author IS NULL OR a.author = :author)
              AND (:forumId IS NULL OR a.forumId = :forumId)
              AND (:tag IS NULL OR EXISTS (
                    SELECT 1
                    FROM NovelArticleTag at, NovelTag tag
                    WHERE at.articleId = a.id
                      AND tag.id = at.tagId
                      AND tag.normalizedName = :tag
              ))
              AND (:favorite IS NULL OR :favorite = false OR EXISTS (
                    SELECT 1
                    FROM NovelArticleFavorite fav
                    WHERE fav.articleId = a.id
                      AND fav.userId = :userId
              ))
            """)
    Page<NovelArticleSummaryRowDTO> searchSummariesByPattern(@Param("keywordEnabled") boolean keywordEnabled,
                                                             @Param("keywordPattern") String keywordPattern,
                                                             @Param("siteCode") String siteCode,
                                                             @Param("category") String category,
                                                             @Param("author") String author,
                                                             @Param("forumId") String forumId,
                                                             @Param("tag") String normalizedTag,
                                                             @Param("favorite") Boolean favorite,
                                                             @Param("userId") Long userId,
                                                             Pageable pageable);

    @Query("SELECT DISTINCT a.category FROM NovelArticle a WHERE a.category IS NOT NULL AND a.category <> '' ORDER BY a.category")
    java.util.List<String> findDistinctCategories();

    @Query("SELECT DISTINCT a.author FROM NovelArticle a WHERE a.author IS NOT NULL AND a.author <> '' ORDER BY a.author")
    java.util.List<String> findDistinctAuthors();

    @Query("SELECT DISTINCT a.forumName FROM NovelArticle a WHERE a.forumName IS NOT NULL AND a.forumName <> '' ORDER BY a.forumName")
    java.util.List<String> findDistinctForumNames();

    @Query("SELECT a.id FROM NovelArticle a ORDER BY a.lastCrawledAt DESC, a.id DESC")
    List<Long> findAllIds();
}
