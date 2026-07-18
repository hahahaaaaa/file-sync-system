package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.NovelTag;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface NovelTagRepository extends JpaRepository<NovelTag, Long> {
    Optional<NovelTag> findByNormalizedName(String normalizedName);
    java.util.List<NovelTag> findAllByOrderByNameAsc();
}
