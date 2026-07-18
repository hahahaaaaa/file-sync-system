package com.synccloud.filesync.service.duplicate;

import java.util.List;
import java.util.Map;

/**
 * 重复文件扫描器接口
 * <p>
 * 实现此接口可添加新的扫描来源（如百度网盘、阿里云OSS等）
 */
public interface DuplicateScanner {
    /**
     * 扫描指定目录下的文件
     *
     * @param context 扫描上下文
     * @return 收集到的文件元数据列表
     */
    List<Map<String, Object>> scan(ScanContext context);
}
