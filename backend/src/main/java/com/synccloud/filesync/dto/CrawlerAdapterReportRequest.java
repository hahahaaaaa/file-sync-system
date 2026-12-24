package com.synccloud.filesync.dto;

import lombok.Data;

import java.util.List;

@Data
public class CrawlerAdapterReportRequest {
    private String workerInstance;
    private List<AdapterItem> adapters;

    @Data
    public static class AdapterItem {
        private String adapter;
        private String displayName;
        private Object capabilities;
    }
}
