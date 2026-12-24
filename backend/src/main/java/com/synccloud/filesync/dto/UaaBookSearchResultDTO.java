package com.synccloud.filesync.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/** UAA 在线书架搜索结果。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UaaBookSearchResultDTO {
    private List<UaaBookItemDTO> items;
    private int page;
    private int size;
    private int totalCount;
    private int totalPage;
}
