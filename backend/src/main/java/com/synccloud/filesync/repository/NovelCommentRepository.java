package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelComment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NovelCommentRepository extends JpaRepository<NovelComment, Long> {
    List<NovelComment> findByArticleIdOrderByFloorNoAsc(Long articleId);
}
