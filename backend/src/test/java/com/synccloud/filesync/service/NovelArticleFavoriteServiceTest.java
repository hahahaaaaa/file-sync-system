package com.synccloud.filesync.service;

import com.synccloud.filesync.entity.NovelArticleFavorite;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleFavoriteRepository;
import com.synccloud.filesync.repository.NovelArticleRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NovelArticleFavoriteServiceTest {
    @Mock
    private NovelArticleFavoriteRepository favoriteRepository;
    @Mock
    private NovelArticleRepository articleRepository;

    @Test
    void favoriteShouldBeIdempotentWhenRecordExists() {
        NovelArticleFavorite existing = NovelArticleFavorite.builder()
                .userId(0L)
                .articleId(52L)
                .build();
        when(articleRepository.existsById(52L)).thenReturn(true);
        when(favoriteRepository.findByUserIdAndArticleId(0L, 52L)).thenReturn(Optional.of(existing));

        NovelArticleFavorite result = createService().favorite(null, 52L);

        assertSame(existing, result);
        verify(favoriteRepository, never()).save(any());
    }

    @Test
    void unfavoriteShouldBeIdempotent() {
        when(articleRepository.existsById(52L)).thenReturn(true);

        createService().unfavorite(null, 52L);

        verify(favoriteRepository).deleteByUserIdAndArticleId(0L, 52L);
    }

    @Test
    void favoriteShouldRejectMissingArticle() {
        when(articleRepository.existsById(52L)).thenReturn(false);

        assertThrows(BusinessException.class, () -> createService().favorite(null, 52L));

        verify(favoriteRepository, never()).save(any());
    }

    private NovelArticleFavoriteService createService() {
        return new NovelArticleFavoriteService(favoriteRepository, articleRepository);
    }
}
