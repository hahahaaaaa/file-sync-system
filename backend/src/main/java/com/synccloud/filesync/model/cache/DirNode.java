package com.synccloud.filesync.model.cache;

import java.util.ArrayList;
import java.util.List;

/**
 * 目录节点
 */
public class DirNode {
    private final String id;
    private final String name;
    private final String path;
    private final String parentId;
    private final boolean loaded;
    private final List<String> childDirIds;
    private final List<FileNode> files;
    private String contentSignature;

    public DirNode(String id, String name, String path, String parentId) {
        this(id, name, path, parentId, false);
    }

    public DirNode(String id, String name, String path, String parentId, boolean loaded) {
        this.id = id;
        this.name = name;
        this.path = path;
        this.parentId = parentId;
        this.loaded = loaded;
        this.childDirIds = new ArrayList<>();
        this.files = new ArrayList<>();
        this.contentSignature = "";
    }

    public String id() { return id; }
    public String name() { return name; }
    public String path() { return path; }
    public String parentId() { return parentId; }
    public boolean loaded() { return loaded; }
    public List<String> childDirIds() { return childDirIds; }
    public List<FileNode> files() { return files; }
    public String contentSignature() { return contentSignature; }
    public void setContentSignature(String contentSignature) { this.contentSignature = contentSignature; }

    public DirNode copyCleared() {
        return new DirNode(this.id, this.name, this.path, this.parentId, this.loaded);
    }

    public DirNode copyWithNameAndPath(String name, String path, String parentId) {
        return new DirNode(this.id, name, path, parentId, this.loaded);
    }

    public DirNode copyWithMeta(String name, String path, String parentId) {
        DirNode n = new DirNode(this.id, name, path, parentId, this.loaded);
        n.childDirIds.addAll(this.childDirIds);
        n.files.addAll(this.files);
        n.contentSignature = this.contentSignature;
        return n;
    }

    public DirNode copyClearedLoaded(boolean loaded) {
        return new DirNode(this.id, this.name, this.path, this.parentId, loaded);
    }

    public DirNode copyWithMetaLoaded(String name, String path, String parentId, boolean loaded) {
        DirNode n = new DirNode(this.id, name, path, parentId, loaded);
        n.childDirIds.addAll(this.childDirIds);
        n.files.addAll(this.files);
        n.contentSignature = this.contentSignature;
        return n;
    }
}
