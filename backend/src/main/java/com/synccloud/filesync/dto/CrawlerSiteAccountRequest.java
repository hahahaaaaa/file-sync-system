package com.synccloud.filesync.dto;

import com.synccloud.filesync.entity.CrawlerSiteAccount;
import lombok.Data;

@Data
public class CrawlerSiteAccountRequest {
    private String siteCode;
    private String label;
    private String loginName;
    private String password;
    private Boolean memberChapters;
    private Integer priority;
    private CrawlerSiteAccount.Status status;
    /** 每日章节上限：省略=不修改，0=不限，负数或 >100000 拒绝。 */
    private Integer dailyChapterLimit;
}
