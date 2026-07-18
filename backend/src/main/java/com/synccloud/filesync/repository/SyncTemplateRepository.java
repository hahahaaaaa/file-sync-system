package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.SyncTemplate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface SyncTemplateRepository extends JpaRepository<SyncTemplate, Long> {
    List<SyncTemplate> findAllByOrderByCreatedAtDesc();
    Optional<SyncTemplate> findByTemplateName(String templateName);
    boolean existsByTemplateName(String templateName);
}
