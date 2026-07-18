package com.synccloud.filesync.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Data
public class NovelReadingProgressUpdateRequest {
    @NotNull(message = "chapterId不能为空")
    private Long chapterId;

    private Integer chapterNo;

    @DecimalMin(value = "0.00", message = "progressPercent不能小于0")
    @DecimalMax(value = "100.00", message = "progressPercent不能大于100")
    private BigDecimal progressPercent;

    @Min(value = 0, message = "paragraphIndex不能小于0")
    private Integer paragraphIndex;

    @Min(value = 0, message = "paragraphOffset不能小于0")
    private Integer paragraphOffset;

    private String contentHash;

    private LocalDateTime clientUpdatedAt;
}
