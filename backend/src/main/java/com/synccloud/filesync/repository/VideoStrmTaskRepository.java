package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.VideoStrmTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface VideoStrmTaskRepository extends JpaRepository<VideoStrmTask, Long> {
    List<VideoStrmTask> findByEnabledTrue();
    List<VideoStrmTask> findByRealTimeWatchEnabledTrue();
    List<VideoStrmTask> findByProbeEnabledTrue();
    List<VideoStrmTask> findByWebhookEnabledTrue();
}
