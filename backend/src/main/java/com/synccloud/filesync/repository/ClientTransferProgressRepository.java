package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.ClientTransferProgress;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface ClientTransferProgressRepository extends JpaRepository<ClientTransferProgress, String> {
    List<ClientTransferProgress> findByClientIdOrderByUpdatedAtDesc(String clientId);
}
