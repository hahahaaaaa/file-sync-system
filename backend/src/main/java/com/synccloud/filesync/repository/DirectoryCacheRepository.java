package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.DirectoryCache;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.List;

@Repository
public interface DirectoryCacheRepository extends JpaRepository<DirectoryCache, Long> {
    
    Optional<DirectoryCache> findByDirectoryPath(String directoryPath);
    
    Optional<DirectoryCache> findFirstByDirectoryId(String directoryId);
    
    List<DirectoryCache> findByDirectoryPathStartingWith(String pathPrefix);
    
    @Modifying
    @Query("DELETE FROM DirectoryCache d WHERE d.expiresAt < :now")
    int deleteExpiredCaches(LocalDateTime now);
    
    @Query("SELECT d FROM DirectoryCache d WHERE d.expiresAt < :now")
    List<DirectoryCache> findExpiredCaches(LocalDateTime now);
    
    @Modifying
    @Query("UPDATE DirectoryCache d SET d.version = 0 WHERE d.version IS NULL")
    int initNullVersions();
}
