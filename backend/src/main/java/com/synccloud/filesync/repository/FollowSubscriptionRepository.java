package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.FollowSubscription;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface FollowSubscriptionRepository extends JpaRepository<FollowSubscription, Long> {
    Optional<FollowSubscription> findByArticleId(Long articleId);

    boolean existsByArticleId(Long articleId);

    List<FollowSubscription> findByEnabledTrueAndPausedFalseOrderByIdAsc();
}
