package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelTag;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface NovelTagRepository extends JpaRepository<NovelTag, Long> {
    Optional<NovelTag> findByNormalizedName(String normalizedName);

    java.util.List<NovelTag> findAllByOrderByNameAsc();

    /** 页面标签下拉只取前 N 条（标签可能上万条，全量返回会让书库首屏很重）。 */
    List<NovelTag> findAllByOrderByNameAsc(Pageable pageable);
}
