package com.synccloud.filesync.mapper;

import com.synccloud.filesync.dto.CloudAccountDTO;
import com.synccloud.filesync.entity.CloudAccount;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.ReportingPolicy;

@Mapper(componentModel = "spring", unmappedTargetPolicy = ReportingPolicy.IGNORE)
public interface CloudAccountMapper {

    /**
     * Entity → DTO（安全输出，脱敏 accessKeySecret 和 sessionToken）
     * 注意：调用方需在 toSafeDto 结果上额外确保 accessKeySecret=null 和 sessionToken=null
     */
    @Mapping(target = "accessKeySecret", ignore = true)
    @Mapping(target = "sessionToken", ignore = true)
    CloudAccountDTO toSafeDto(CloudAccount entity);

    /**
     * DTO → Entity（创建场景，忽略 id/createdAt/updatedAt 由 JPA 生成）
     */
    @Mapping(target = "id", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    CloudAccount toEntity(CloudAccountDTO dto);
}
