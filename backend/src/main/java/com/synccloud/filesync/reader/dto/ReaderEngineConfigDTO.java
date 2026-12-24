package com.synccloud.filesync.reader.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/** G38: reader_engine_config 单行配置。 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReaderEngineConfigDTO {
    private Long id;
    private String browserProfileId;
    private String updatedAt;
}
