package com.synccloud.filesync.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * 同步配置属性
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "sync")
public class SyncProperties {
    
    private String localBasePath;
    private String defaultSyncDirection = "BIDIRECTIONAL";
    private boolean deleteSyncEnabled = true;
    private boolean keepCloudOnLocalDelete = false;
    
    /**
     * 获取文件下载地址的并发线程数，默认15
     */
    private int fetchUrlThreads = 3;
    
    /**
     * 文件监控事件防抖延迟（秒），默认5秒
     * 在最后一次修改后等待指定秒数才触发同步事件
     */
    private int fileWatchDebounceSeconds = 60;
    
    /**
     * 文件监控忽略列表（支持通配符）
     */
    private List<String> fileWatchIgnorePatterns = List.of(
        "~$*",           // Office临时文件
        "*.tmp",         // 临时文件
        "*.temp",        // 临时文件
        ".DS_Store",     // macOS元数据
        "Thumbs.db",     // Windows缩略图
        "desktop.ini",   // Windows桌面配置
        ".git",          // Git目录
        ".svn",          // SVN目录
        "node_modules",  // Node.js依赖
        "__pycache__"    // Python缓存
    );

    /**
     * 手工上传（浏览器上传）最大文件大小限制（MB），null/<=0 表示不限制
     */
    private Long manualUploadMaxSizeMB = 2048L;
}
