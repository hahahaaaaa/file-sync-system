package com.synccloud.filesync.storage;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StorageObject {
    private String key;
    private String name;
    private StorageObjectType type;
    private Long size;
    private String etag;
    private LocalDateTime lastModified;
}

