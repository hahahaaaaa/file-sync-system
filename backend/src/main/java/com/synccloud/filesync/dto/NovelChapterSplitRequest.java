package com.synccloud.filesync.dto;

import lombok.Data;

/**
 * 重新拆分目录：把一章里塞了多章正文的合并章节按标题切开。
 * <p>
 * {@code renumber=true}（默认）时，拆分后按目录顺序把全书章号重排成 1..N，
 * 否则新章沿用解析出的标题章号（可能与后续章节重复）。
 */
@Data
public class NovelChapterSplitRequest {
    private Boolean renumber = true;
}
