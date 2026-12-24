package com.synccloud.filesync.dto;

import lombok.Data;

/**
 * worker 回传的单张漫画图片（base64）。落库时由后端上传对象存储，PG 只存 object key。
 */
@Data
public class NovelChapterImagePayload {
    private Integer order;
    private String sourceUrl;
    private String mime;
    private String base64;
    private String sha256;
}
