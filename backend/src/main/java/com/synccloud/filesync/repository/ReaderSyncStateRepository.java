package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.ReaderSyncState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ReaderSyncStateRepository extends JpaRepository<ReaderSyncState, Long> {

    Optional<ReaderSyncState> findByArticleIdAndReaderBaseUrl(Long articleId, String readerBaseUrl);

    @Query("SELECT r FROM ReaderSyncState r WHERE r.articleId IN :articleIds")
    List<ReaderSyncState> findByArticleIdIn(@Param("articleIds") List<Long> articleIds);

    List<ReaderSyncState> findByStatusOrderByUpdatedAtAsc(String status);
}
