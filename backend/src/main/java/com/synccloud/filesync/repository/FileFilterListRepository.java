package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.FileFilterList;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface FileFilterListRepository extends JpaRepository<FileFilterList, Long> {

    List<FileFilterList> findByListType(FileFilterList.ListType listType);

    List<FileFilterList> findByListTypeOrderByCreatedAtDesc(FileFilterList.ListType listType);

    List<FileFilterList> findByListTypeAndCreatedAtGreaterThanEqualOrderByCreatedAtDesc(
            FileFilterList.ListType listType,
            LocalDateTime startDate);

    List<FileFilterList> findByListTypeAndCreatedAtLessThanEqualOrderByCreatedAtDesc(
            FileFilterList.ListType listType,
            LocalDateTime endDate);

    List<FileFilterList> findByListTypeAndCreatedAtBetweenOrderByCreatedAtDesc(
            FileFilterList.ListType listType,
            LocalDateTime startDate,
            LocalDateTime endDate);

    Optional<FileFilterList> findByFileIdAndListType(String fileId, FileFilterList.ListType listType);

    Optional<FileFilterList> findByBaseCodeAndListType(String baseCode, FileFilterList.ListType listType);

    List<FileFilterList> findByListTypeAndFileIdIn(FileFilterList.ListType listType, List<String> fileIds);

    List<FileFilterList> findByListTypeAndBaseCodeIn(FileFilterList.ListType listType, List<String> baseCodes);

    List<FileFilterList> findBySyncTaskId(Long syncTaskId);

    boolean existsByFileIdAndListType(String fileId, FileFilterList.ListType listType);

    boolean existsByBaseCodeAndListType(String baseCode, FileFilterList.ListType listType);

}
