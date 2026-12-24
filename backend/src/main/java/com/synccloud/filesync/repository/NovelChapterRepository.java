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
    @Query(value = """
            SELECT coalesce(left(nullif(c.content_text, ''), 1200),
                (SELECT left(s.content_text, 1200) FROM novel_content_segment s
                 WHERE s.chapter_id=c.id AND s.article_id=c.article_id AND length(s.content_text)>0
                 ORDER BY s.segment_no LIMIT 1))
            FROM novel_chapter c WHERE c.article_id=:article AND c.id=:chapter AND c.merged_into_id IS NULL
            """, nativeQuery = true)
    Optional<String> dedupeExcerpt(@Param("article") Long article, @Param("chapter") Long chapter);

    @Query("""
            select c.id from NovelChapter c
            where c.articleId = :articleId and c.mergedIntoId is null
              and c.contentType = 'novel' and c.sourceId is not null
              and (c.imageObjectKeys is null or c.imageObjectKeys in ('', '[]'))
              and (
                (coalesce(c.sourceSite, :site) = 'uaa' and :site = 'uaa'
                  and (c.contentText like '%[插图]%' or c.contentText like '%【插图】%'
                    or (c.contentText is null and exists (select s.id from NovelContentSegment s
                      where s.chapterId = c.id and (s.contentText like '%[插图]%' or s.contentText like '%【插图】%')))))
                or (coalesce(c.sourceSite, :site) = 'pixiv' and c.sourceId not like 'split:%'
                  and (c.contentText like '%[uploadedimage:%' or c.contentText like '%[pixivimage:%'
                    or (c.contentText is null and exists (select s.id from NovelContentSegment s
                      where s.chapterId = c.id and (s.contentText like '%[uploadedimage:%' or s.contentText like '%[pixivimage:%')))))
              )
            order by c.chapterNo, c.id
            """)
    List<Long> findMissingIllustrations(@Param("articleId") Long articleId, @Param("site") String site);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from NovelChapter c where c.id = :id and c.articleId = :articleId and c.mergedIntoId is null")
    Optional<NovelChapter> lockForReaderCache(@Param("articleId") Long articleId, @Param("id") Long id);

    /**
     * 列表/详情只需要「每本小说最新一章」的摘要字段。
     * 用接口投影接收，避免把 content_* 大字段一起查出来。
     */
    interface LatestChapterView {
        Long getId();

        Long getArticleId();

        String getSourceId();

        Integer getChapterNo();

        String getTitle();

        String getContentHash();

        String getSourceUrl();

        Double getPornRate();

        String getContentState();
    }

    /**
     * 目录顺序读取（方法名沿用历史命名，实际排序键已改为 {@code sequence_no}）。
     *
     * <p>为什么不用 chapter_no：同一本书的 uaa / pixiv 两套章号都从 1 开始，
     * 按 chapter_no 排序会把两个来源拉链式穿插。排序键统一为合并后重编的 sequence_no。</p>
     */
    @Query("SELECT c FROM NovelChapter c WHERE c.articleId = :articleId "
            + "AND c.mergedIntoId IS NULL "
            + "ORDER BY c.sequenceNo ASC, c.id ASC")
    List<NovelChapter> findByArticleIdOrderByChapterNoAsc(@Param("articleId") Long articleId);

    /**
     * 重排专用：**包含已软合并的行**。
     *
     * <p>已合并行的 {@code merged_into_id} 指向保留章，是「非主轴来源」唯一的定位锚点：
     * 若不带上它们，合并后残留的少数未合并章（感言/更新通知）会失去锚点、全被排到第 1 章后面。</p>
     */
    @Query("SELECT c FROM NovelChapter c WHERE c.articleId = :articleId")
    List<NovelChapter> findByArticleIdForOrdering(@Param("articleId") Long articleId);

    // 唯一索引也包含被软合并、拆分的章节。
    Optional<NovelChapter> findByArticleIdAndSourceSiteAndSourceSeq(Long articleId, String sourceSite, Integer sourceSeq);

    /** 同书同源已有的最大源内序号，用于后端兜底分配（worker 未上报 sourceSeq 时）。 */
    @Query("SELECT COALESCE(MAX(c.sourceSeq), 0) FROM NovelChapter c "
            + "WHERE c.articleId = :articleId AND c.sourceSite = :sourceSite")
    int maxSourceSeq(@Param("articleId") Long articleId, @Param("sourceSite") String sourceSite);

    /**
     * 文章字数派生值：已入库、未被软合并的正篇章节合计。
     * PENDING 空壳不算（决策 D1），合集章与已合并的重复章也不算。
     */
    @Query("SELECT COALESCE(SUM(c.wordCount), 0) FROM NovelChapter c "
            + "WHERE c.articleId = :articleId AND c.mergedIntoId IS NULL "
            + "AND c.contentState = 'READY' "
            + "AND (c.chapterRole IS NULL OR c.chapterRole <> 'collection')")
    long sumReadyWordCount(@Param("articleId") Long articleId);

    // 只校准有有效章节的小说，避免无章节的整篇正文或纯目录被归零。
    @Query(value = """
            SELECT a.id, a.word_count, COALESCE(SUM(c.word_count), 0)
            FROM novel_article a JOIN novel_chapter c ON c.article_id = a.id
            WHERE a.id > :afterId AND (:site = '' OR a.site_code = :site)
              AND COALESCE(a.content_type,'novel') = 'novel'
              AND c.content_state = 'READY' AND c.merged_into_id IS NULL
              AND COALESCE(c.chapter_role,'main') <> 'collection'
            GROUP BY a.id, a.word_count
            HAVING a.word_count IS NULL OR a.word_count <> COALESCE(SUM(c.word_count), 0)
            ORDER BY a.id LIMIT :batchSize
            """, nativeQuery = true)
    List<Object[]> findWordCountDifferences(@Param("site") String site, @Param("afterId") long afterId,
                                             @Param("batchSize") int batchSize);

    /**
     * 有目录但没有正文的章节（手动同步目录 / 按需阅读只拉了目录时留下的空壳）。
     * 小说看 content_text，音频看 audio_url，漫画看 image_object_keys。
     */
    @Query("SELECT c FROM NovelChapter c WHERE c.articleId = :articleId "
            + "AND (c.contentText IS NULL OR c.contentText = '') "
            + "AND (c.audioUrl IS NULL OR c.audioUrl = '') "
            + "AND (c.imageObjectKeys IS NULL OR c.imageObjectKeys = '') "
            + "AND c.mergedIntoId IS NULL "
            + "ORDER BY c.chapterNo")
    List<NovelChapter> findMissingContentByArticleId(@Param("articleId") Long articleId);

    List<NovelChapter> findByArticleIdAndSourceIdIn(Long articleId, java.util.Collection<String> sourceIds);

    Optional<NovelChapter> findByArticleIdAndSourceId(Long articleId, String sourceId);

    // 分段长章的主表正文为空。检查分段是否真实存在，不能只看字数或目录状态。
    @Query(value = """
            WITH ready AS (
            SELECT c.id, c.source_id, c.source_site FROM novel_chapter c
            WHERE c.article_id = :article AND (c.merged_into_id IS NULL OR
                 (c.chapter_role = 'collection' AND EXISTS (SELECT 1 FROM novel_chapter first_part
                    WHERE first_part.id = c.merged_into_id AND first_part.article_id = c.article_id
                      AND first_part.content_state = 'READY')))
              AND COALESCE(c.content_state, 'READY') = 'READY'
              AND (length(c.content_text)>0
                   OR length(c.audio_url)>0 OR length(c.image_object_keys)>0
                   OR EXISTS (SELECT 1 FROM novel_content_segment seg WHERE seg.chapter_id = c.id))
            )
            SELECT source_id FROM ready WHERE COALESCE(source_site, :primarySite) = :site
              AND length(source_id)>0 AND source_id NOT LIKE 'split:%'
            UNION
            SELECT s.chapter_source_id FROM ready c JOIN novel_chapter_source s ON s.chapter_id = c.id
              WHERE s.site_code = :site AND s.source_id = :source
            """, nativeQuery = true)
    List<String> readySourceIds(@Param("site") String site, @Param("source") String source,
                                @Param("article") Long article, @Param("primarySite") String primarySite);

    @Query(value = "SELECT chapter_id FROM novel_chapter_source WHERE site_code = :site AND source_id = :source AND chapter_source_id = :chapter", nativeQuery = true)
    Optional<Long> linkedChapterId(@Param("site") String site, @Param("source") String source, @Param("chapter") String chapter);

    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "INSERT INTO novel_chapter_source(site_code, source_id, chapter_source_id, chapter_id) VALUES (:site,:source,:chapter,:id)", nativeQuery = true)
    void linkChapter(@Param("site") String site, @Param("source") String source, @Param("chapter") String chapter, @Param("id") Long id);

    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "DELETE FROM novel_chapter_source WHERE site_code = :site AND source_id = :source AND chapter_source_id = :chapter", nativeQuery = true)
    void unlinkChapter(@Param("site") String site, @Param("source") String source, @Param("chapter") String chapter);

    List<NovelChapter> findByArticleIdAndContentHashAndMergedIntoIdIsNull(Long articleId, String contentHash);

    List<NovelChapter> findByArticleIdAndChapterNoAndMergedIntoIdIsNull(Long articleId, Integer chapterNo);

    int countByArticleId(Long articleId);

    @Query("""
            SELECT new com.synccloud.filesync.dto.NovelChapterSummaryDTO(
                c.id,
                c.articleId,
                c.sourceId,
                c.chapterNo,
                c.title,
                c.contentHash,
                c.sourceUrl,
                c.pornRate,
                c.contentState,
                c.sourceSite,
                c.volumeSourceId,
                c.volumeNo,
                c.volumeTitle
            )
            FROM NovelChapter c
            WHERE c.articleId = :articleId
              AND c.mergedIntoId IS NULL
            ORDER BY c.sequenceNo ASC, c.id ASC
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
                c.sourceUrl,
                c.pornRate,
                c.contentState,
                c.sourceSite,
                c.volumeSourceId,
                c.volumeNo,
                c.volumeTitle
            )
            FROM NovelChapter c
            WHERE c.articleId = :articleId
              AND c.mergedIntoId IS NULL
            ORDER BY c.sequenceNo ASC, c.id ASC
            """)
    Page<NovelChapterSummaryDTO> findSummariesByArticleIdOrderByChapterNoAsc(@Param("articleId") Long articleId, Pageable pageable);

    /**
     * 章节编辑页的行数据：用 length(content_text) 只算长度、不搬正文大字段。
     * 排序与阅读页一致：chapter_no 升序，同号按 id 升序，保证「重排前」看到的就是用户看到的顺序。
     */
    @Query("""
            SELECT new com.synccloud.filesync.dto.NovelChapterAdminDTO(
                c.id,
                c.chapterNo,
                c.sequenceNo,
                c.sourceChapterNo,
                c.title,
                c.contentState,
                c.wordCount,
                length(c.contentText),
                c.sourceUrl,
                c.sourceId
            )
            FROM NovelChapter c
            WHERE c.articleId = :articleId
              AND c.mergedIntoId IS NULL
            ORDER BY c.sequenceNo ASC, c.id ASC
            """)
    List<com.synccloud.filesync.dto.NovelChapterAdminDTO> findAdminRowsByArticleId(@Param("articleId") Long articleId);

    /** 阅读页目录轮询：只回 id / 章号 / 缓存状态 / 字数。 */
    @Query("""
            SELECT new com.synccloud.filesync.dto.NovelChapterStateDTO(
                c.id,
                c.chapterNo,
                c.contentState,
                c.wordCount
            )
            FROM NovelChapter c
            WHERE c.articleId = :articleId
              AND c.mergedIntoId IS NULL
            ORDER BY c.sequenceNo ASC, c.id ASC
            """)
    List<com.synccloud.filesync.dto.NovelChapterStateDTO> findStatesByArticleId(@Param("articleId") Long articleId);

    /**
     * 取每本小说的最新一章。
     * <p>
     * 不能再用 NOT EXISTS 反连接：PostgreSQL 对「article_id IN (20 个参数) + NOT EXISTS」
     * 会选 Hash Anti Join + 对 novel_chapter 全表 Seq Scan（表约 8.8GB / 28 万行），
     * 单次 0.5~0.9s；单本长篇小说（几千章）还会退化成 O(n²) 自连接（实测 2965 章约 500ms）。
     * LATERAL + LIMIT 1 每本书只走一次 (article_id, chapter_no) 索引，20 本约 2~3ms。
     */
    @Query(value = """
            SELECT c.id AS "id",
                   c.article_id AS "articleId",
                   c.source_id AS "sourceId",
                   c.chapter_no AS "chapterNo",
                   c.title AS "title",
                   c.content_hash AS "contentHash",
                   c.source_url AS "sourceUrl",
                   c.porn_rate AS "pornRate",
                   c.content_state AS "contentState"
            FROM novel_article a
            JOIN LATERAL (
                SELECT nc.id,
                       nc.article_id,
                       nc.source_id,
                       nc.chapter_no,
                       nc.title,
                       nc.content_hash,
                       nc.source_url,
                       nc.porn_rate,
                       nc.content_state
                FROM novel_chapter nc
                WHERE nc.article_id = a.id
                  AND nc.merged_into_id IS NULL
                ORDER BY nc.sequence_no DESC, nc.id DESC
                LIMIT 1
            ) c ON TRUE
            WHERE a.id IN (:articleIds)
            """, nativeQuery = true)
    List<LatestChapterView> findLatestSummariesByArticleIdIn(@Param("articleIds") List<Long> articleIds);
}
