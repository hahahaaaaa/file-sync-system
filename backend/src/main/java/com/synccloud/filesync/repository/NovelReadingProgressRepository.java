package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelReadingProgress;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NovelReadingProgressRepository extends JpaRepository<NovelReadingProgress, Long> {
    Optional<NovelReadingProgress> findByUserIdAndArticleId(Long userId, Long articleId);

    List<NovelReadingProgress> findByUserIdOrderByLastReadAtDesc(Long userId, Pageable pageable);

    void deleteByUserIdAndArticleId(Long userId, Long articleId);

    void deleteByArticleId(Long articleId);
}
