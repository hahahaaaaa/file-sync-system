package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.EsHistorySyncState;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface EsHistorySyncStateRepository extends JpaRepository<EsHistorySyncState, String> {
}

