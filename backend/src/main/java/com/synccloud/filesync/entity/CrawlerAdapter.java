package com.synccloud.filesync.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * worker 适配器注册表：worker 启动时上报，后端用于站点类型校验与前端下拉。
 */
@Data
@Entity
@Table(name = "crawler_adapter")
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CrawlerAdapter {
    @Id
    @Column(length = 64)
    private String adapter;

    @Column(name = "display_name", length = 128)
    private String displayName;

    @Column(name = "capabilities_json", columnDefinition = "TEXT")
    private String capabilitiesJson;

    @Column(name = "task_form_schema_json", columnDefinition = "TEXT")
    private String taskFormSchemaJson;

    @Column(name = "options_schema_json", columnDefinition = "TEXT")
    private String optionsSchemaJson;

    @Column(name = "worker_instance", length = 128)
    private String workerInstance;

    @Column(name = "reported_at")
    private LocalDateTime reportedAt;
}
