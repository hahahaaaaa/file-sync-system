package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelArticleTag;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface NovelArticleTagRepository extends JpaRepository<NovelArticleTag, Long> {
    List<NovelArticleTag> findByArticleId(Long articleId);
    List<NovelArticleTag> findByArticleIdIn(Collection<Long> articleIds);
    void deleteByArticleId(Long articleId);
}
