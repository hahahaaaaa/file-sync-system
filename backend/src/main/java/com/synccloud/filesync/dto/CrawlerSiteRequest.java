package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class CrawlerSiteRequest {
    private String code;
    private String name;
    private String baseUrl;
    private String adapter;
    private String profileId;
    private String remark;
    private Boolean enabled;
    private Object options;

    /** 站点代理；非空时校验存在/启用/范围匹配。 */
    private Long proxyId;

    /** true 表示显式清空站点代理；不传或 false 表示不修改。 */
    private Boolean clearProxy;

    /** 跨站排重优先级，数值越小越优先。 */
    private Integer dedupePriority;
}
