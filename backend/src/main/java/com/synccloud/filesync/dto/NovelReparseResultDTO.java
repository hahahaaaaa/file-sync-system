package com.synccloud.filesync.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class NovelReparseResultDTO {
    private Long articleId;
    private Long chapterId;
    private boolean changed;
    private Long oldWordCount;
    private Long newWordCount;
    private String oldContentHash;
    private String newContentHash;
    private List<String> warnings;
    private List<NovelReparseResultDTO> chapters;
}
