package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.VideoStrmMapping;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface VideoStrmMappingRepository extends JpaRepository<VideoStrmMapping, Long> {
    List<VideoStrmMapping> findByTaskId(Long taskId);

    List<VideoStrmMapping> findByTaskIdAndStatus(Long taskId, VideoStrmMapping.Status status);

    Page<VideoStrmMapping> findByTaskIdAndStatus(Long taskId, VideoStrmMapping.Status status, Pageable pageable);

    @Query("""
            SELECT m FROM VideoStrmMapping m
            WHERE m.taskId = :taskId
              AND (:status IS NULL OR m.status = :status)
              AND (
                 :keyword IS NULL OR :keyword = ''
                 OR LOWER(m.videoName) LIKE LOWER(CONCAT('%', :keyword, '%'))
                 OR LOWER(m.strmPath) LIKE LOWER(CONCAT('%', :keyword, '%'))
                 OR CAST(m.id AS string) LIKE CONCAT('%', :keyword, '%')
              )
            """)
    Page<VideoStrmMapping> searchByTask(@Param("taskId") Long taskId,
                                       @Param("status") VideoStrmMapping.Status status,
                                       @Param("keyword") String keyword,
                                       Pageable pageable);

    Optional<VideoStrmMapping> findByTaskIdAndFileId(Long taskId, String fileId);

    Optional<VideoStrmMapping> findTopByTaskIdAndStrmPath(Long taskId, String strmPath);

    Optional<VideoStrmMapping> findByTaskIdAndVideoName(Long taskId, String videoName);
}
