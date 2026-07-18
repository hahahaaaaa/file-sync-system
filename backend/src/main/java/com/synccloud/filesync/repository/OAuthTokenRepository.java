package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.OAuthToken;
import com.synccloud.filesync.storage.StorageProvider;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.List;

@Repository
public interface OAuthTokenRepository extends JpaRepository<OAuthToken, Long> {
    
    Optional<OAuthToken> findByAccountId(String accountId);
    
    Optional<OAuthToken> findByActiveTrue();

    Optional<OAuthToken> findFirstByActiveTrueOrderByUpdatedAtDesc();
    
    List<OAuthToken> findAllByActiveTrue();

    List<OAuthToken> findAllByProvider(StorageProvider provider);

    List<OAuthToken> findAllByProviderAndActiveTrue(StorageProvider provider);

    Optional<OAuthToken> findFirstByProviderAndActiveTrueOrderByUpdatedAtDesc(StorageProvider provider);

    /**
     * 根据账号ID直接删除令牌（使用原生SQL避免锁竞争）
     */
    @Modifying
    @Query(value = "DELETE FROM oauth_token WHERE account_id = :accountId", nativeQuery = true)
    int deleteByAccountIdNative(@Param("accountId") String accountId);
}
