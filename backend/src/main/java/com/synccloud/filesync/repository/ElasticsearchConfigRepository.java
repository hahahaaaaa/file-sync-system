package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.ElasticsearchConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ElasticsearchConfigRepository extends JpaRepository<ElasticsearchConfig, Long> {
    List<ElasticsearchConfig> findByEnabledTrue();
    Optional<ElasticsearchConfig> findFirstByEnabledTrue();
}
