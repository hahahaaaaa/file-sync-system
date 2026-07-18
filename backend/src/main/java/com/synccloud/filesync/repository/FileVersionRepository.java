package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.FileVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface FileVersionRepository extends JpaRepository<FileVersion, Long> {

    List<FileVersion> findByFileIdAndSourceOrderByVersionDesc(String fileId, String source);

    @Query("SELECT MAX(fv.version) FROM FileVersion fv WHERE fv.fileId = :fileId AND fv.source = :source")
    Integer findMaxVersionByFileIdAndSource(@Param("fileId") String fileId, @Param("source") String source);

    Optional<FileVersion> findByFileIdAndSourceAndVersion(String fileId, String source, Integer version);

    List<FileVersion> findByFileIdOrderByCreatedAtDesc(String fileId);
}
