package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * L4 白名单：人工确认「同名不同书」的 book_key，不参与自动合并与整本跳过（§B4.1）。
 */
@Data
@Entity
@Table(name = "novel_dedupe_ignore")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class NovelDedupeIgnore {
    @Id
    @Column(name = "book_key", length = 256)
    private String bookKey;

    @Column(length = 512)
    private String reason;

    @Column(name = "created_at")
    private LocalDateTime createdAt;
}
