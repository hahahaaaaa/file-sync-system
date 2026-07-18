package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.ReaderConnectionConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface ReaderConnectionConfigRepository extends JpaRepository<ReaderConnectionConfig, Long> {
    Optional<ReaderConnectionConfig> findFirstByOrderByIdAsc();
}
