package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import lombok.Builder;


/**
 * 本地文件信息DTO
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LocalFileDTO {
    
    private String name;
    private String path;
    private boolean isDir;
    private long size;
    private long updated;
    private Long created;
    
    /**
     * 文件类型（扩展名）
     */
    private String fileType;
    
    /**
     * 是否为隐藏文件
     */
    private boolean hidden;
    
    /**
     * 文件权限信息
     */
    private String permissions;
    
    /**
     * 父目录路径
     */
    private String parentPath;
}
