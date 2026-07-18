package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "novel_comment", indexes = {
        @Index(name = "idx_novel_comment_article_floor", columnList = "article_id,floor_no")
})
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelComment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "article_id", nullable = false)
    private Long articleId;

    @Column(name = "source_comment_id", length = 128)
    private String sourceCommentId;

    @Column(length = 128)
    private String author;

    @Column(columnDefinition = "TEXT")
    private String content;

    @Column(name = "floor_no")
    private Integer floorNo;

    @Column(name = "created_at_source")
    private LocalDateTime createdAtSource;
}
