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
}
