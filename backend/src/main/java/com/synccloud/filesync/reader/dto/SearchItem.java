package com.synccloud.filesync.reader.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/** G16: SearchBook -> SearchItem 映射结果。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SearchItem {
    private String bookUrl;
    private String origin;
    private String originName;
    private String name;
    private String author;
    private String kind;
    private String coverUrl;
    private String intro;
    private String wordCount;
    private String latestChapterTitle;
    private String tocUrl;
    private String infoHtml;
    private Integer type;

    /** 分组并发搜索时由编排层回填：来源书源主键，正文接口按它定位。 */
    private Long bookSourceId;
    /** 来源书源显示名；单源搜索时为 null，不影响既有链路。 */
    private String bookSourceName;
    /** 来源书源分组名，未分组统一 __UNGROUPED__。 */
    private String bookSourceGroup;
    /** 去重合并时「有多少个书源命中同一本书」。 */
    private Integer sourceHitCount;
    /**
     * 同一本书的全部命中来源（含当前这条），每项含 bookSourceId / bookSourceName /
     * bookUrl / origin。前端据此在详情页换源解析，首个源解不出目录时可切到其它源。
     */
    private List<Map<String, Object>> altSources;
}
