package com.synccloud.filesync.storage;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StorageListResult {
    private List<StorageObject> objects;
    private String nextMarker;
    private boolean truncated;
}

