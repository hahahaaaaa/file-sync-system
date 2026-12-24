package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** 在线书架卡片的富化结果：封面 + 肉量。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UaaBookMetaDTO {
    private String novelId;
    private String title;
    private Double pornRate;
    private String coverUrl;
}
