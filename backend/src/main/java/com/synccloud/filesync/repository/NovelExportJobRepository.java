package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelExportJob;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface NovelExportJobRepository extends JpaRepository<NovelExportJob, Long> {
}
