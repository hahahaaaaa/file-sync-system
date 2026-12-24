package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/** 在线书架搜索 / 按需补章请求。 */
@Data
@NoArgsConstructor
public class UaaSearchRequest {
    private String keyword;
    private int page = 1;
    private int size = 20;
    /** 选中的 UAA 站点账户；为空时 worker 按 priority 自动选号。 */
    private Long accountId;
}
