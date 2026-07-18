package com.synccloud.filesync.mapper;

import com.synccloud.filesync.dto.SyncTaskDTO;
import com.synccloud.filesync.entity.SyncTask;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

import java.util.Arrays;
import java.util.List;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface SyncTaskMapper {

    /**
     * DTO → Entity（用于 create/update）
     * id、status、createdAt、updatedAt 由 JPA/业务层管理，不从 DTO 映射
     * fileTypeFilter/customExtensions 等 List<String> ↔ String（逗号拼接）字段需 Service 层手动处理
     * 含默认值的字段（downloadThreads、downloadMode、conflictStrategy 等）
     * 由 Service 层在 mapper 调用后补充默认值
     */
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "fileTypeFilter", ignore = true)
    @Mapping(target = "customExtensions", ignore = true)
    @Mapping(target = "excludeFileTypeFilter", ignore = true)
    @Mapping(target = "excludeCustomExtensions", ignore = true)
    @Mapping(target = "specificFiles", ignore = true)
    SyncTask toEntity(SyncTaskDTO dto);

    /**
     * Entity → DTO（用于读取展示）
     * fileTypeFilter/customExtensions 等 String（逗号拼接）↔ List<String> 字段需 Service 层手动处理
     */
    @Mapping(target = "fileTypeFilter", ignore = true)
    @Mapping(target = "customExtensions", ignore = true)
    @Mapping(target = "excludeFileTypeFilter", ignore = true)
    @Mapping(target = "excludeCustomExtensions", ignore = true)
    @Mapping(target = "specificFiles", ignore = true)
    SyncTaskDTO toDto(SyncTask entity);

    // 工具方法：供 Service 层转换 List<String> ↔ 逗号拼接 String
    default String joinList(List<String> list) {
        if (list == null || list.isEmpty()) return null;
        return String.join(",", list);
    }

    default List<String> splitString(String str) {
        if (str == null || str.isBlank()) return null;
        return Arrays.asList(str.split(","));
    }
}
