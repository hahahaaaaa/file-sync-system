package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelArticleFavorite;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NovelArticleFavoriteRepository extends JpaRepository<NovelArticleFavorite, Long> {
    Optional<NovelArticleFavorite> findByUserIdAndArticleId(Long userId, Long articleId);

    List<NovelArticleFavorite> findByUserIdAndArticleIdIn(Long userId, List<Long> articleIds);

    void deleteByUserIdAndArticleId(Long userId, Long articleId);

    List<NovelArticleFavorite> findByArticleId(Long articleId);

    void deleteByArticleId(Long articleId);
}
