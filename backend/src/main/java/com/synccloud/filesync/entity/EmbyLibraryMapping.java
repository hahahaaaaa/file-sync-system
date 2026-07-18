package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Table(name = "emby_library_mapping")
@Data
public class EmbyLibraryMapping {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long embyAccountId;

    @Column(nullable = false)
    private String libraryId;

    @Column(nullable = false)
    private String libraryName;

    @Column(nullable = false)
    private Long qbittorrentAccountId;

    private String qbCategory;

    @Column(nullable = false)
    private String downloadPath;

    @Column(nullable = false)
    private Boolean autoRefresh = true;

    @Column(nullable = false)
    private Boolean syncDelete = true;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    @PrePersist
    public void prePersist() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
