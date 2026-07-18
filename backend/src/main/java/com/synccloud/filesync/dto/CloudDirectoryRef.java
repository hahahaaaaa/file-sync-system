package com.synccloud.filesync.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Map;

@JsonIgnoreProperties(ignoreUnknown = true)
public class CloudDirectoryRef {
    private String id;
    private String path;

    public CloudDirectoryRef() {
    }

    public CloudDirectoryRef(String id, String path) {
        this.id = id;
        this.path = path;
    }

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public CloudDirectoryRef(Object value) {
        if (value instanceof String s) {
            this.id = s;
            this.path = null;
            return;
        }
        if (value instanceof Map<?, ?> m) {
            Object idObj = getFirstValue(m, "id", "fid", "directoryId", "file_id", "fileId");
            Object pathObj = getFirstValue(m, "path", "directoryPath", "dirPath", "fullPath", "name", "fn");
            this.id = idObj != null ? String.valueOf(idObj) : null;
            this.path = pathObj != null ? String.valueOf(pathObj) : null;
        }
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getPath() {
        return path;
    }

    public void setPath(String path) {
        this.path = path;
    }

    private Object getFirstValue(Map<?, ?> m, String... keys) {
        for (String key : keys) {
            Object value = m.get(key);
            if (value != null) return value;
        }
        return null;
    }
}
