package com.synccloud.filesync.entity;

import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.time.LocalDateTime;
import com.synccloud.filesync.storage.StorageProvider;

/**
 * OAuth令牌实体
 */
@Data
@Entity
@Table(name = "oauth_token")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class OAuthToken {
    
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    
    @Column(unique = true)
    private String accountId;
    
    private String accountName;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(32)")
    private StorageProvider provider;
    
    @Column(columnDefinition = "TEXT")
    private String accessToken;
    
    @Column(columnDefinition = "TEXT")
    private String refreshToken;
    
    private String clientId;
    
    private String clientSecret;
    
    private String redirectUri;
    
    private LocalDateTime expiresAt;
    
    private boolean active;

    private Boolean requiresReauth;
    
    private LocalDateTime createdAt;
    
    private LocalDateTime updatedAt;
    
    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
        updatedAt = LocalDateTime.now();
        if (provider == null) provider = StorageProvider.CLOUD115;
        if (requiresReauth == null) requiresReauth = false;
    }
    
    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
        if (provider == null) provider = StorageProvider.CLOUD115;
        if (requiresReauth == null) requiresReauth = false;
    }
    
    public boolean isExpired() {
        return expiresAt != null && LocalDateTime.now().isAfter(expiresAt);
    }

    public boolean needs115Reauth() {
        return (provider == null || provider == StorageProvider.CLOUD115)
                && (Boolean.TRUE.equals(requiresReauth)
                    || (isExpired() && (refreshToken == null || refreshToken.isBlank())));
    }
    
    public boolean needsRefresh(int minutesBefore) {
        if (expiresAt == null) return true;
        return LocalDateTime.now().plusMinutes(minutesBefore).isAfter(expiresAt);
    }
}
