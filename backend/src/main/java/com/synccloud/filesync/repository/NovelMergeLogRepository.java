package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelMergeLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NovelMergeLogRepository extends JpaRepository<NovelMergeLog, Long> {
    List<NovelMergeLog> findByBookKeyOrderByIdAsc(String bookKey);

    Page<NovelMergeLog> findAllByOrderByIdDesc(Pageable pageable);
}
