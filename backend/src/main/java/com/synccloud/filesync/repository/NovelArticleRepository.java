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

    @Query(value = "SELECT article_id FROM novel_article_source WHERE site_code = :site AND source_id = :source", nativeQuery = true)
    Optional<Long> linkedArticleId(@Param("site") String site, @Param("source") String source);

    @Query(value = "SELECT source_id FROM novel_article_source WHERE site_code = :site AND source_id IN (:ids)", nativeQuery = true)
    List<String> linkedSourceIds(@Param("site") String site, @Param("ids") List<String> ids);

    @Query(value = "SELECT COUNT(*) FROM novel_article_source WHERE article_id = :id", nativeQuery = true)
    long countLinkedSources(@Param("id") Long id);

    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "INSERT INTO novel_article_source(site_code, source_id, article_id) VALUES (:site, :source, :id)", nativeQuery = true)
    void linkSource(@Param("site") String site, @Param("source") String source, @Param("id") Long id);

    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "UPDATE novel_article_source SET article_id = :target WHERE article_id = :old", nativeQuery = true)
    void moveSources(@Param("old") Long oldId, @Param("target") Long targetId);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM NovelArticle a WHERE a.id = :id")
    Optional<NovelArticle> lockArticle(@Param("id") Long id);

    boolean existsBySiteCodeAndSourceId(String siteCode, String sourceId);

    @Query("SELECT DISTINCT a.sourceId FROM NovelArticle a WHERE a.siteCode = :siteCode AND a.sourceId IN :sourceIds")
    List<String> findExistingSourceIds(@Param("siteCode") String siteCode, @Param("sourceIds") List<String> sourceIds);

    List<NovelArticle> findTop200BySiteCodeAndMetadataJsonContainingOrderByLastCrawledAtDesc(String siteCode, String marker);

    List<NovelArticle> findBySiteCodeAndSourceIdIn(String siteCode, java.util.Collection<String> sourceIds);

    /**
     * 原子累加字数：LAZY 书按"读一章累一章"维护 word_count（见 UAA 在线阅读方案 §5.3.1）。
     * 用 UPDATE 而不是 merge 实体，避免并发读章时互相覆盖。
     */
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = false)
    @Query("UPDATE NovelArticle a SET a.wordCount = COALESCE(a.wordCount, 0) + :words WHERE a.id = :id")
    int incrementWordCount(@Param("id") Long id, @Param("words") long words);

    default Page<NovelArticleSummaryRowDTO> searchSummaries(String keyword,
                                                            String siteCode,
                                                            String category,
                                                            String author,
                                                            String forumId,
                                                            String normalizedTag,
                                                            Boolean favorite,
                                                            Long userId,
                                                            String contentType,
                                                            Pageable pageable) {
        boolean keywordEnabled = keyword != null && !keyword.isBlank();
        String keywordPattern = keywordEnabled
                ? "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%"
                : "";
        // 分类字段可能是 "架空历史,奇幻,异能" 这种组合值；按逗号边界匹配，
        // 选「奇幻」也能命中组合分类，同时避免「历史」误命中「架空历史」。
        String categoryValue = category == null || category.isBlank() ? null : category.trim();
        String categoryPrefix = categoryValue == null ? null : categoryValue + ",%";
        String categorySuffix = categoryValue == null ? null : "%," + categoryValue;
        String categoryMiddle = categoryValue == null ? null : "%," + categoryValue + ",%";
        return searchSummariesByPattern(
                keywordEnabled,
                keywordPattern,
                siteCode,
                categoryValue,
                categoryPrefix,
                categorySuffix,
                categoryMiddle,
                author,
                forumId,
                normalizedTag,
                favorite,
                userId,
                contentType == null || contentType.isBlank() ? null : contentType.trim(),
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
                a.pornRate,
                a.firstSeenAt,
                a.lastCrawledAt,
                a.contentType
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
              AND (:category IS NULL OR a.category = :category
                   OR a.category LIKE :categoryPrefix
                   OR a.category LIKE :categorySuffix
                   OR a.category LIKE :categoryMiddle)
              AND (:author IS NULL OR a.author = :author)
              AND (:forumId IS NULL OR a.forumId = :forumId)
              AND (:tag IS NULL OR EXISTS (
                    SELECT 1
                    FROM NovelArticleTag at, NovelTag tag
                    WHERE at.articleId = a.id
                      AND tag.id = at.tagId
                      AND tag.normalizedName = :tag
              ))
              AND (:contentType IS NULL OR a.contentType = :contentType
                   OR (:contentType = 'novel' AND a.contentType IS NULL))
              AND (:favorite IS NULL OR :favorite = false OR EXISTS (
                    SELECT 1
                    FROM NovelArticleFavorite fav
                    WHERE fav.articleId = a.id
                      AND fav.userId = :userId
              ))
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
              AND (:category IS NULL OR a.category = :category
                   OR a.category LIKE :categoryPrefix
                   OR a.category LIKE :categorySuffix
                   OR a.category LIKE :categoryMiddle)
              AND (:author IS NULL OR a.author = :author)
              AND (:forumId IS NULL OR a.forumId = :forumId)
              AND (:tag IS NULL OR EXISTS (
                    SELECT 1
                    FROM NovelArticleTag at, NovelTag tag
                    WHERE at.articleId = a.id
                      AND tag.id = at.tagId
                      AND tag.normalizedName = :tag
              ))
              AND (:contentType IS NULL OR a.contentType = :contentType
                   OR (:contentType = 'novel' AND a.contentType IS NULL))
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
                                                             @Param("categoryPrefix") String categoryPrefix,
                                                             @Param("categorySuffix") String categorySuffix,
                                                             @Param("categoryMiddle") String categoryMiddle,
                                                             @Param("author") String author,
                                                             @Param("forumId") String forumId,
                                                             @Param("tag") String normalizedTag,
                                                             @Param("favorite") Boolean favorite,
                                                             @Param("userId") Long userId,
                                                             @Param("contentType") String contentType,
                                                             Pageable pageable);

    /** 同书其它来源（按 book_key 分组，用于按章合并与重复整改）。 */
    List<NovelArticle> findByBookKeyOrderByIdAsc(String bookKey);

    List<NovelArticle> findByBookKeyAndIdNotOrderByIdAsc(String bookKey, Long id);

    /** 有 book_key 且重复的书（整改扫描用）。 */
    @Query("""
            SELECT a.bookKey FROM NovelArticle a
            WHERE a.bookKey IS NOT NULL
            GROUP BY a.bookKey
            HAVING COUNT(a.id) > 1
            ORDER BY COUNT(a.id) DESC
            """)
    List<String> findDuplicateBookKeys();
    @Query("SELECT DISTINCT a.category FROM NovelArticle a WHERE a.category IS NOT NULL AND a.category <> '' ORDER BY a.category")
    java.util.List<String> findDistinctCategories();

    @Query("SELECT DISTINCT a.author FROM NovelArticle a WHERE a.author IS NOT NULL AND a.author <> '' ORDER BY a.author")
    java.util.List<String> findDistinctAuthors();

    /** 页面作者下拉只取前 N 条（作者数可能上万，全量返回会让书库首屏很重）。 */
    @Query("SELECT DISTINCT a.author FROM NovelArticle a WHERE a.author IS NOT NULL AND a.author <> '' ORDER BY a.author")
    java.util.List<String> findDistinctAuthors(org.springframework.data.domain.Pageable pageable);

    @Query("SELECT DISTINCT a.forumName FROM NovelArticle a WHERE a.forumName IS NOT NULL AND a.forumName <> '' ORDER BY a.forumName")
    java.util.List<String> findDistinctForumNames();

    @Query("SELECT a.id FROM NovelArticle a ORDER BY a.lastCrawledAt DESC, a.id DESC")
    List<Long> findAllIds();
}
