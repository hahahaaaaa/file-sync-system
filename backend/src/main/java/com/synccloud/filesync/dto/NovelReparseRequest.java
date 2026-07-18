package com.synccloud.filesync.dto;

import lombok.Data;

@Data
public class NovelReparseRequest {
    private String source = "HTML";
    private Boolean applyReplaceRules = true;
    private Boolean refreshMarkdown = true;
    private Boolean refreshHtml = false;
    private Boolean fallbackToText = false;
    private Boolean publishReaderEvent = true;
    private Boolean dryRun = false;
}
