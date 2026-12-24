package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelContentSegment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NovelContentSegmentRepository extends JpaRepository<NovelContentSegment, Long> {
    List<NovelContentSegment> findByArticleIdAndChapterIdIsNullOrderBySegmentNoAsc(Long articleId);

    List<NovelContentSegment> findByChapterIdOrderBySegmentNoAsc(Long chapterId);

    List<NovelContentSegment> findByArticleIdOrderBySegmentNoAsc(Long articleId);

    void deleteByArticleIdAndChapterIdIsNull(Long articleId);

    void deleteByArticleId(Long articleId);

    void deleteByChapterId(Long chapterId);

    /** 章节正文是否落在分段表（>2MB 章节）。 */
    boolean existsByChapterId(Long chapterId);
}
