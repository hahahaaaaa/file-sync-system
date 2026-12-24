package com.synccloud.filesync.repository;

import com.synccloud.filesync.entity.FileFilterList;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface FileFilterListRepository extends JpaRepository<FileFilterList, Long> {

    // ---- 文件名单（同步 / 排重）：必须限定 scope=FILE，避免采集作品名单混进同步流程 ----

    @Query("select f from FileFilterList f where f.listType = :listType and f.scope = 'FILE'")
    List<FileFilterList> findFileScopedByListType(@Param("listType") FileFilterList.ListType listType);

    @Query("select f from FileFilterList f where f.listType = :listType and f.scope = 'FILE' "
            + "order by f.createdAt desc")
    List<FileFilterList> findFileScopedByListTypeOrderByCreatedAtDesc(@Param("listType") FileFilterList.ListType listType);

    @Query("select f from FileFilterList f where f.listType = :listType and f.scope = 'FILE' "
            + "and f.createdAt >= :startDate order by f.createdAt desc")
    List<FileFilterList> findFileScopedByListTypeAndCreatedAtGreaterThanEqualOrderByCreatedAtDesc(
            @Param("listType") FileFilterList.ListType listType,
            @Param("startDate") LocalDateTime startDate);

    @Query("select f from FileFilterList f where f.listType = :listType and f.scope = 'FILE' "
            + "and f.createdAt <= :endDate order by f.createdAt desc")
    List<FileFilterList> findFileScopedByListTypeAndCreatedAtLessThanEqualOrderByCreatedAtDesc(
            @Param("listType") FileFilterList.ListType listType,
            @Param("endDate") LocalDateTime endDate);

    @Query("select f from FileFilterList f where f.listType = :listType and f.scope = 'FILE' "
            + "and f.createdAt between :startDate and :endDate order by f.createdAt desc")
    List<FileFilterList> findFileScopedByListTypeAndCreatedAtBetweenOrderByCreatedAtDesc(
            @Param("listType") FileFilterList.ListType listType,
            @Param("startDate") LocalDateTime startDate,
            @Param("endDate") LocalDateTime endDate);

    @Query("select f from FileFilterList f where f.listType = :listType and f.scope = 'FILE' "
            + "and f.fileId in :fileIds")
    List<FileFilterList> findFileScopedByListTypeAndFileIdIn(@Param("listType") FileFilterList.ListType listType,
                                                            @Param("fileIds") List<String> fileIds);

    @Query("select f from FileFilterList f where f.listType = :listType and f.scope = 'FILE' "
            + "and f.baseCode in :baseCodes")
    List<FileFilterList> findFileScopedByListTypeAndBaseCodeIn(@Param("listType") FileFilterList.ListType listType,
                                                             @Param("baseCodes") List<String> baseCodes);

    @Query("select f from FileFilterList f where f.scope = 'FILE' and f.syncTaskId = :syncTaskId")
    List<FileFilterList> findFileScopedBySyncTaskId(@Param("syncTaskId") Long syncTaskId);

    // ---- 采集作品名单（worker 采集时拉取） ----

    @Query("select f from FileFilterList f where f.scope = 'CRAWL' and f.enabled = true "
            + "order by f.listType asc, f.createdAt desc")
    List<FileFilterList> findCrawlEntries();

    @Query("select f from FileFilterList f where f.scope = 'CRAWL' "
            + "and (:siteCode is null or f.siteCode is null or f.siteCode = :siteCode) "
            + "and f.enabled = true order by f.listType asc, f.createdAt desc")
    List<FileFilterList> findCrawlEntriesForSite(@Param("siteCode") String siteCode);

    boolean existsByScopeAndListTypeAndMatchTypeAndFileId(FileFilterList.Scope scope,
                                                          FileFilterList.ListType listType,
                                                          FileFilterList.MatchType matchType,
                                                          String fileId);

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
