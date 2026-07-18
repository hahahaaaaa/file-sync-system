package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "novel_article_favorite", uniqueConstraints = {
        @UniqueConstraint(name = "uk_novel_article_favorite_user_article", columnNames = {"user_id", "article_id"})
}, indexes = {
        @Index(name = "idx_novel_article_favorite_user_time", columnList = "user_id,favorited_at"),
        @Index(name = "idx_novel_article_favorite_article", columnList = "article_id")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelArticleFavorite {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "article_id", nullable = false)
    private Long articleId;

    @Column(name = "favorited_at", nullable = false)
    private LocalDateTime favoritedAt;

    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        if (favoritedAt == null) {
            favoritedAt = now;
        }
    }
}
