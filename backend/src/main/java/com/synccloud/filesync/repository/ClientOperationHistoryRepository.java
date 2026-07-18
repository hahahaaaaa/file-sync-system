package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.ClientOperationHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ClientOperationHistoryRepository extends JpaRepository<ClientOperationHistory, Long> {
    List<ClientOperationHistory> findTop100ByClientIdOrderByOperationTimeDesc(String clientId);
}
