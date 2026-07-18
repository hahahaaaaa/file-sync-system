package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.NovelArticleFavorite;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleFavoriteRepository;
import com.synccloud.filesync.repository.NovelArticleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class NovelArticleFavoriteService {
    private final NovelArticleFavoriteRepository favoriteRepository;
    private final NovelArticleRepository articleRepository;

    @Transactional
    public NovelArticleFavorite favorite(Long userId, Long articleId) {
        Long resolvedUserId = resolveUserId(userId);
        ensureArticleExists(articleId);
        return favoriteRepository.findByUserIdAndArticleId(resolvedUserId, articleId)
                .orElseGet(() -> favoriteRepository.save(NovelArticleFavorite.builder()
                        .userId(resolvedUserId)
                        .articleId(articleId)
                        .favoritedAt(LocalDateTime.now())
                        .build()));
    }

    @Transactional
    public void unfavorite(Long userId, Long articleId) {
        Long resolvedUserId = resolveUserId(userId);
        ensureArticleExists(articleId);
        favoriteRepository.deleteByUserIdAndArticleId(resolvedUserId, articleId);
    }

    public Long resolveUserId(Long userId) {
        return userId == null || userId < 0 ? NovelReadingProgressService.DEFAULT_USER_ID : userId;
    }

    private void ensureArticleExists(Long articleId) {
        if (!articleRepository.existsById(articleId)) {
            throw new BusinessException("小说不存在: " + articleId);
        }
    }
}
