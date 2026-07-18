package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;

import java.util.List;

/**
 * 批量删除重复文件请求DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DuplicateDeleteRequest {
    
    private Long groupId;
    private List<String> keepFileIds;
    private List<String> deleteFileIds;
}
