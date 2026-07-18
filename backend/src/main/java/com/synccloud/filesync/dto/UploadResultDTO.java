package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

/**
 * 上传结果DTO
 * 包含上传后的完整信息，支持断点续传
 */
@Data
@Builder
public class UploadResultDTO {
    
    /**
     * 上传任务唯一ID，用于断点续传
     */
    private String pickCode;
    
    /**
     * 文件ID（秒传成功时返回）
     */
    private String fileId;
    
    /**
     * 文件SHA1
     */
    private String sha1;
    
    /**
     * 上传状态：1=非秒传，2=秒传
     */
    private Integer status;
    
    /**
     * OSS Bucket
     */
    private String bucket;
    
    /**
     * OSS Object
     */
    private String object;
    
    /**
     * 目标路径
     */
    private String target;
    
    /**
     * 是否秒传成功
     */
    public boolean isQuickUpload() {
        return status != null && status == 2;
    }
    
    /**
     * 是否需要上传到OSS
     */
    public boolean needsOssUpload() {
        return status != null && status == 1 && bucket != null && object != null;
    }
}
