package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import java.time.LocalDateTime;

@Entity
@Table(name = "elasticsearch_config")
@Data
public class ElasticsearchConfig {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String hosts;

    private String apiKey;

    private String username;

    private String password;

    @Column(nullable = false)
    private Boolean enabled = true;

    @Column(nullable = false)
    private Boolean verifyCerts = false;

    private Integer timeout = 30;

    private Integer maxRetries = 3;

    @Column(nullable = false)
    private Boolean retryOnTimeout = true;

    private String indexPrefix = "filesync";

    @Column(nullable = false)
    private Integer bufferSize = 200;

    @Column(nullable = false)
    private Integer flushIntervalSeconds = 10;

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
