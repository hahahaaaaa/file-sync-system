package com.synccloud.filesync.service;

import com.synccloud.filesync.dto.NovelReadingProgressDTO;
import com.synccloud.filesync.dto.NovelReadingProgressUpdateRequest;
import com.synccloud.filesync.entity.NovelArticle;
import com.synccloud.filesync.entity.NovelChapter;
import com.synccloud.filesync.entity.NovelReadingProgress;
import com.synccloud.filesync.exception.BusinessException;
import com.synccloud.filesync.repository.NovelArticleRepository;
import com.synccloud.filesync.repository.NovelChapterRepository;
import com.synccloud.filesync.repository.NovelReadingProgressRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class NovelReadingProgressService {
    public static final Long DEFAULT_USER_ID = 0L;

    private final NovelReadingProgressRepository progressRepository;
    private final NovelArticleRepository articleRepository;
    private final NovelChapterRepository chapterRepository;
    private final NovelCrawlHistoryService crawlHistoryService;

    public Optional<NovelReadingProgressDTO> getProgress(Long userId, Long articleId) {
        Long resolvedUserId = resolveUserId(userId);
        ensureArticleExists(articleId);
        return progressRepository.findByUserIdAndArticleId(resolvedUserId, articleId)
                .map(this::toDto);
    }

    public List<NovelReadingProgressDTO> listRecent(Long userId, int size) {
        Long resolvedUserId = resolveUserId(userId);
        int resolvedSize = Math.min(Math.max(size, 1), 100);
        return progressRepository.findByUserIdOrderByLastReadAtDesc(
                        resolvedUserId,
                        PageRequest.of(0, resolvedSize))
                .stream()
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public NovelReadingProgressDTO saveProgress(Long userId, Long articleId, NovelReadingProgressUpdateRequest request) {
        if (request == null) {
            throw new BusinessException("阅读进度不能为空");
        }
        Long resolvedUserId = resolveUserId(userId);
        NovelArticle article = articleRepository.findById(articleId)
                .orElseThrow(() -> new BusinessException("小说不存在: " + articleId));
        NovelChapter chapter = chapterRepository.findById(request.getChapterId())
                .orElseThrow(() -> new BusinessException("章节不存在: " + request.getChapterId()));
        if (!Objects.equals(chapter.getArticleId(), articleId)) {
            throw new BusinessException("章节不属于该小说");
        }

        NovelReadingProgress progress = progressRepository.findByUserIdAndArticleId(resolvedUserId, articleId)
                .orElseGet(() -> NovelReadingProgress.builder()
                        .userId(resolvedUserId)
                        .articleId(article.getId())
                        .build());
        progress.setChapterId(chapter.getId());
        progress.setChapterNo(request.getChapterNo() != null ? request.getChapterNo() : chapter.getChapterNo());
        progress.setProgressPercent(normalizePercent(request.getProgressPercent()));
        progress.setParagraphIndex(request.getParagraphIndex() == null ? 0 : request.getParagraphIndex());
        progress.setParagraphOffset(request.getParagraphOffset() == null ? 0 : request.getParagraphOffset());
        progress.setContentHash(blankToNull(request.getContentHash()) != null
                ? blankToNull(request.getContentHash())
                : chapter.getContentHash());
        progress.setLastReadAt(request.getClientUpdatedAt() != null
                ? request.getClientUpdatedAt()
                : LocalDateTime.now());
        progress.setFinishedAt(isFinished(progress.getProgressPercent()) ? progress.getLastReadAt() : null);
        NovelReadingProgress saved = progressRepository.save(progress);
        // 「最近观看」同时进历史记录板块（按 book 10 分钟节流）。
        // 放到提交之后写：历史表插入失败时不会把阅读进度事务标成 rollback-only。
        recordReadingAfterCommit(article, chapter);
        return toDto(saved, article, chapter);
    }

    private void recordReadingAfterCommit(NovelArticle article, NovelChapter chapter) {
        Runnable write = () -> {
            try {
                crawlHistoryService.recordReading(article.getId(), chapter.getId(), chapter.getTitle(),
                        chapter.getChapterNo(), article.getTitle(), article.getSiteCode(), article.getSourceUrl());
            } catch (Exception ignored) {
                // 历史记录失败不影响阅读进度
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    write.run();
                }
            });
            return;
        }
        write.run();
    }

    @Transactional
    public void deleteProgress(Long userId, Long articleId) {
        Long resolvedUserId = resolveUserId(userId);
        progressRepository.deleteByUserIdAndArticleId(resolvedUserId, articleId);
    }

    private Long resolveUserId(Long userId) {
        return userId == null || userId < 0 ? DEFAULT_USER_ID : userId;
    }

    private void ensureArticleExists(Long articleId) {
        if (!articleRepository.existsById(articleId)) {
            throw new BusinessException("小说不存在: " + articleId);
        }
    }

    private BigDecimal normalizePercent(BigDecimal value) {
        BigDecimal percent = value == null ? BigDecimal.ZERO : value;
        if (percent.compareTo(BigDecimal.ZERO) < 0) {
            percent = BigDecimal.ZERO;
        }
        if (percent.compareTo(BigDecimal.valueOf(100)) > 0) {
            percent = BigDecimal.valueOf(100);
        }
        return percent.setScale(2, RoundingMode.HALF_UP);
    }

    private boolean isFinished(BigDecimal value) {
        return value != null && value.compareTo(BigDecimal.valueOf(99.99)) >= 0;
    }

    private NovelReadingProgressDTO toDto(NovelReadingProgress progress) {
        NovelArticle article = articleRepository.findById(progress.getArticleId()).orElse(null);
        NovelChapter chapter = chapterRepository.findById(progress.getChapterId()).orElse(null);
        return toDto(progress, article, chapter);
    }

    private NovelReadingProgressDTO toDto(NovelReadingProgress progress, NovelArticle article, NovelChapter chapter) {
        return NovelReadingProgressDTO.builder()
                .userId(progress.getUserId())
                .articleId(progress.getArticleId())
                .articleTitle(article != null ? article.getTitle() : null)
                .author(article != null ? article.getAuthor() : null)
                .coverUrl(article != null ? article.getCoverUrl() : null)
                .chapterId(progress.getChapterId())
                .chapterNo(progress.getChapterNo())
                .chapterTitle(chapter != null ? chapter.getTitle() : null)
                .progressPercent(progress.getProgressPercent())
                .paragraphIndex(progress.getParagraphIndex())
                .paragraphOffset(progress.getParagraphOffset())
                .contentHash(progress.getContentHash())
                .lastReadAt(progress.getLastReadAt())
                .updatedAt(progress.getUpdatedAt())
                .finishedAt(progress.getFinishedAt())
                .build();
    }

    private String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
