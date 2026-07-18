package com.synccloud.filesync.service;

import java.util.List;
import java.util.Map;

/**
 * 回收站服务接口 — 设计为可扩展，支持不同云存储提供商接入
 */
public interface RecycleBinService {

    /**
     * 获取回收站文件列表
     *
     * @param limit     单页记录数（1-200）
     * @param offset    偏移量
     * @param accountId 账号ID，为 null 时使用默认账号
     * @return 包含 items(列表)、total(总数)、offset、limit 的 Map
     */
    Map<String, Object> list(int limit, int offset, String accountId) throws Exception;

    /**
     * 还原回收站中的文件/文件夹
     *
     * @param tids      回收站条目 ID 列表（最多1150个）
     * @param accountId 账号ID，为 null 时使用默认账号
     */
    Map<String, Object> revert(List<String> tids, String accountId) throws Exception;

    /**
     * 删除回收站中的文件/文件夹
     *
     * @param tids      回收站条目 ID 列表；传 null 或空列表表示清空回收站
     * @param accountId 账号ID，为 null 时使用默认账号
     */
    boolean delete(List<String> tids, String accountId) throws Exception;
}
