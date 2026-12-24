package com.synccloud.filesync.reader.dto;

import java.util.List;

/** G30/G31/P6：音频 18 条 / 图片 6 条的验收视图。 */
public final class MediaAcceptanceDTO {

    private MediaAcceptanceDTO() {
    }

    /** 单条书源验收结果。staticOk=离线规则检查，onlineOk=在线首章探测（null 表示未测）。 */
    public record Item(Long id, String name, String type, boolean staticOk, Boolean onlineOk, String message) {
    }

    /** type=audio|image；target 为清单口径（音频 15/18、图片 4/6）。 */
    public record Report(String type, int total, int staticPass, int onlinePass,
                         int target, boolean onlineChecked, List<Item> items, String note) {
    }

    public record Stats(long total, long enabledForReader, long text, long audio,
                        long image, long download, long ok, long error) {
    }
}
