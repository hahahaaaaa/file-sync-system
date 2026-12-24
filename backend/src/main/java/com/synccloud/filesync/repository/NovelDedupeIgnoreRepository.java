package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelDedupeIgnore;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NovelDedupeIgnoreRepository extends JpaRepository<NovelDedupeIgnore, String> {
    List<NovelDedupeIgnore> findAllByOrderByCreatedAtDesc();
}
