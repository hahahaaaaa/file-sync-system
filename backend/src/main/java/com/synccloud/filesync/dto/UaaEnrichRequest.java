package com.synccloud.filesync.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/** 在线书架富化请求：一次最多 20 本，已入库的书不会真的打 worker。 */
@Data
@NoArgsConstructor
public class UaaEnrichRequest {
    private List<String> novelIds = new ArrayList<>();
    private Long accountId;
}
