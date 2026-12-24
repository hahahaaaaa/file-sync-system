package com.synccloud.filesync.dto;

import com.synccloud.filesync.entity.CrawlerTask;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.Map;

@Data
public class CrawlerTaskCreateRequest {
    @NotBlank(message = "siteCode不能为空")
    private String siteCode;

    private CrawlerTask.TaskType taskType = CrawlerTask.TaskType.CRAWL_LIST;

    private String startUrl;

    private Integer maxPages = 1;

    private Map<String, Object> filters;

    private String sessionProfileId;

    private String proxyMode;

    private Long proxyId;

    private Map<String, Object> options;

    private String cronExpression;

    private Boolean scheduleEnabled;

    /** 内容类型：novel / comic（任务类型枚举不变，用本字段区分漫画，D11）。 */
    private String contentType = "novel";

    /** 任务来源：UAA_API / MANUAL / FOLLOW / SCHEDULE（用于队列分流与额度计量）。 */
    private String taskSource;
}
