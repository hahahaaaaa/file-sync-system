package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Entity
@Table(name = "novel_article_tag", uniqueConstraints = {
        @UniqueConstraint(name = "uk_novel_article_tag", columnNames = {"article_id", "tag_id"})
}, indexes = {
        @Index(name = "idx_novel_article_tag_article", columnList = "article_id"),
        @Index(name = "idx_novel_article_tag_tag", columnList = "tag_id")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelArticleTag {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "article_id", nullable = false)
    private Long articleId;

    @Column(name = "tag_id", nullable = false)
    private Long tagId;

    @Column(nullable = false, length = 32)
    @Builder.Default
    private String source = "site";
}
