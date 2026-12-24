package com.synccloud.filesync.reader.dto;

/**
 * 长任务（分组并发搜索 / 全量书源校验）的实时进度事件，经 SSE 推给前端。
 *
 * @param completed 已完成条数
 * @param total     总条数
 * @param success   其中成功条数
 * @param failed    其中失败条数
 * @param current   最近完成的书源名（展示用）
 * @param status    最近一条的结论：ok / 错误码 / timeout
 * @param percent   0-100
 */
public record ReaderProgressEvent(int completed, int total, int success, int failed,
                                  String current, String status, int percent) {
}
