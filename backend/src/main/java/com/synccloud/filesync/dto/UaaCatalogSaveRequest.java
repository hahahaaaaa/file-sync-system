package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/** 保存 UAA 目录请求：novelId 用字符串，避免 19 位数字在前后端丢精度。 */
@Data
@NoArgsConstructor
public class UaaCatalogSaveRequest {
    private String novelId;
    /** 选中的 UAA 站点账户；为空时 worker 按 priority 自动选号。 */
    private Long accountId;
}
