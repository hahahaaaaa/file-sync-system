package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.FollowCheckLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FollowCheckLogRepository extends JpaRepository<FollowCheckLog, Long> {
    Page<FollowCheckLog> findBySubscriptionIdOrderByIdDesc(Long subscriptionId, Pageable pageable);

    List<FollowCheckLog> findTop20BySubscriptionIdOrderByIdDesc(Long subscriptionId);
}
