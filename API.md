# File Sync System - API 接口文档

> **文档版本**: 2026-05-08
> **接口总数**: 320+ 个  
> **基础路径**: `/api`（Spring Boot context-path）

## 通用响应格式

```json
{"success": true, "message": "操作成功", "data": {...}, "errorCode": null}
```

## 模块概览

| 序号 | 模块 | 路径前缀 | 主要功能 |
|------|------|----------|----------|
| 1 | 认证授权 | `/auth` | 115/百度 OAuth 认证 |
| 2 | 同步任务 | `/sync` | 文件同步、模板、版本管理 |
| 3 | 云端文件 | `/cloud/file` | 115 云端文件操作 |
| 4 | 云账号 | `/cloud-accounts` | 阿里云/腾讯/AWS 账号 |
| 5 | 对象存储 | `/storage` | S3/OSS/COS 文件操作 |
| 6 | 百度网盘 | `/baidu-pan` | 百度网盘文件管理 |
| 7 | 本地文件 | `/local/file` | 本地文件操作 |
| 8 | 历史记录 | `/history` | 同步历史查询导出 |
| 9 | 冲突管理 | `/conflicts` | 同步冲突处理 |
| 10 | 文件排重 | `/duplicates` | 重复文件扫描处理 |
| 11 | 视频 STRM | `/video-strm` | STRM 生成、探测 |
| 12 | Emby 工具 | `/emby` | Emby 媒体库管理 |
| 13-14 | Emby 配置 | `/emby-accounts`, `/emby-library-mappings` | 账号与映射 |
| 15 | Webhook | `/webhook` | Emby/Jellyfin 事件 |
| 16 | 回收站 | `/recycle-bin` | 文件回收管理 |
| 17 | 离线下载 | `/offline` | 115 离线下载任务管理 |
| 18 | 离线操作 | `/api/offline` | 离线操作重放与网络状态 |
| 19 | qBittorrent | `/qbittorrent` | BT 下载管理 |
| 20 | 重命名规则 | `/rename-rules` | 自动重命名 |
| 21 | 传输进度 | `/api/transfer` | 断点续传管理 |
| 22 | 缓存管理 | `/cache` | 目录缓存 |
| 23 | 文件监控 | `/api/file-watch` | 实时监控指标 |
| 24 | 调度器 | `/scheduler` | Quartz 状态 |
| 25 | 日志流 | `/logs` | 日志查询导出 |
| 26 | 告警配置 | `/alert-configs` | 告警规则 |
| 27-28 | 通知配置 | `/notification/*` | 邮件/机器人通知 |
| 29 | ES 配置 | `/elasticsearch-config` | 日志搜索 |
| 30 | STRM 重定向 | `/strm` | 视频流重定向 |
| 31 | WebDAV 服务 | `/webdav` | WebDAV 服务器配置与协议 |
| 32 | 小说采集 | `/crawler` | 爬虫任务、站点、代理、会话、worker 回调 |
| 33 | 小说库 | `/novels` | 小说搜索、详情、章节、阅读进度、标签、导出 |
| 34 | Reader 联动 | `/reader` | Reader 配置、连接测试、书源管理、小说同步 |
| 35 | Reader 书源 | `/public/reader` | Reader 书源公开端点（搜索、详情、目录、正文、封面） |
| 36 | Windows 客户端 | `/clients` | 客户端注册、心跳、历史和传输进度上报 |
| 37 | 监控 | `/actuator` | 健康/指标 |

---

## 1. 认证授权 /auth

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /auth/url | 获取 OAuth 授权 URL |
| GET | /auth/config | 获取默认 OAuth 配置 |
| POST | /auth/token | 使用授权码换取 Token |
| GET | /auth/baidu/callback | 百度网盘 OAuth 回调页面 |
| POST | /auth/refresh | 刷新活跃账号 Token |
| GET | /auth/accounts | 获取所有 OAuth 账号列表 |
| POST | /auth/accounts/{accountId}/activate | 设置活跃账号 |
| POST | /auth/accounts/{accountId}/reactivate | 重新激活账号（含 Token 刷新） |
| DELETE | /auth/accounts/{accountId} | 删除账号 |
| PUT | /auth/accounts/{accountId} | 更新账号名称 |
| GET | /auth/status | 检查认证状态 |
| GET | /auth/diagnose | 网络连接诊断 |

---

## 2. 同步任务 /sync

### 任务管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /sync/tasks | 获取所有同步任务 |
| GET | /sync/tasks/{id} | 获取同步任务详情 |
| POST | /sync/tasks | 创建同步任务 |
| PUT | /sync/tasks/{id} | 更新同步任务 |
| DELETE | /sync/tasks/{id} | 删除同步任务 |
| GET | /sync/tasks/export | 导出所有任务 |
| GET | /sync/tasks/{id}/export | 导出单个任务 |
| POST | /sync/tasks/import | 导入任务 |

### 任务控制

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /sync/tasks/{id}/start | 启动同步任务 |
| POST | /sync/tasks/{id}/pause | 暂停同步任务 |
| POST | /sync/tasks/{id}/stop | 停止同步任务 |
| POST | /sync/tasks/{id}/preview | 同步预览 |
| GET | /sync/tasks/{id}/progress | 获取同步进度 |
| GET | /sync/progress/running | 获取所有运行中任务的进度 |
| GET | /sync/stats | 获取同步统计 |
| GET | /sync/stats/overall | 获取总体统计 |

同步任务请求/响应支持 `executionMode` 字段：`SERVER` 表示由 Spring Boot 后端执行本地路径，`CLIENT` 表示由 Windows 客户端执行本地路径。`CLIENT` 任务不会被后端 Quartz、文件监控或后端手动启动接口执行，必须由 Windows 客户端调用 Tauri 同步执行器处理。Windows 客户端执行器支持任务预览、仅下载、仅上传、双向同步、暂停、恢复、停止、定时托管、实时触发和本机进度展示；本机扫描、删除和下载落盘均在客户端电脑执行。115 下载由后端签发短期直链后交给 Windows Rust 直连下载，云端列表、上传以及其它网盘下载仍按现有后端 API 代理能力执行。客户端执行器会消费任务过滤规则、指定文件、大小范围、删除同步、冲突策略、上传限速、并行下载线程、115 分类轮转和任务黑名单；文件夹打包下载在客户端安全降级为递归文件下载。`hashCompareEnabled` 默认为 `false`，115 分类轮转同步默认按文件名和大小判断本地已存在文件并跳过；设为 `true` 后会继续比较本地 SHA1 与云端 SHA1，同名但大小或 SHA1 不一致时下载云端文件并覆盖本地文件。

### 任务模板

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /sync/templates | 获取同步模板列表 |
| POST | /sync/templates | 创建同步模板 |
| POST | /sync/templates/from-task/{taskId} | 从任务创建模板 |
| POST | /sync/templates/{id}/create-task | 从模板创建任务 |
| DELETE | /sync/templates/{id} | 删除模板 |

### 黑/白名单

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /sync/blacklist | 获取黑名单列表 |
| GET | /sync/whitelist | 获取白名单列表 |
| GET | /sync/blacklist/task/{taskId} | 获取任务黑名单 |
| GET | /sync/whitelist/task/{taskId} | 获取任务白名单 |
| GET | /sync/whitelist/export | 导出白名单（JSON） |
| POST | /sync/whitelist/import | 导入白名单 |
| POST | /sync/blacklist | 添加到黑名单 |
| POST | /sync/blacklist/batch | 批量添加到黑名单 |
| POST | /sync/whitelist | 添加到白名单 |
| DELETE | /sync/filterlist/{id} | 移除黑/白名单条目 |
| POST | /sync/blacklist/batch-remove | 批量从黑名单移除 |
| POST | /sync/blacklist/remove-by-fileid | 按 fileId 批量从黑名单移除 |
| POST | /sync/blacklist/{id}/download | 手动下载黑名单文件 |
| POST | /sync/blacklist/batch-download | 批量下载黑名单文件 |
| GET | /sync/blacklist/export | 导出黑名单（JSON） |
| POST | /sync/blacklist/import | 导入黑名单（JSON） |
| GET | /sync/cloud115/categories | 获取 115 文件分类列表 |

### 风控管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /sync/rate-limit/status | 获取风控状态 |
| POST | /sync/rate-limit/clear | 手动清除风控状态 |
| POST | /sync/rate-limit/clear-queue | 清除待处理请求队列 |
| GET | /sync/rate-limit/policies | 获取风控策略列表 |
| PUT | /sync/rate-limit/policies | 保存风控策略 |

### 并发控制

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /sync/concurrency/status | 获取并发状态 |
| PUT | /sync/concurrency/config | 更新并发配置 |

### 115 异常

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /sync/cloud115/issue/status | 获取 115 账号异常状态 |
| POST | /sync/cloud115/issue/clear | 解除 115 账号异常状态 |

### 文件夹操作

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /sync/folder/download | 使用 pick_code 下载整个文件夹。该接口在后端落盘，拒绝 Windows 盘符、UNC 和 `\\?\` 客户端路径；Windows 客户端同步需使用客户端递归下载。 |
| GET | /sync/folder/info | 获取文件夹详情（含 pick_code） |
| GET | /sync/folder/files | 获取指定目录下文件列表 |
| POST | /sync/selection/stats | 计算选中文件/目录统计信息 |
| GET | /sync/stats/total-synced | 获取总同步字节数 |

### 空间管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /sync/space-info | 获取网盘空间信息 |
| GET | /sync/space-info/all | 获取所有空间信息 |
| GET | /sync/space-info/warnings | 获取空间警告 |

### 版本管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /sync/versions | 获取文件版本 |
| GET | /sync/versions/latest | 获取最新版本 |
| GET | /sync/versions/{versionId} | 获取指定版本 |
| GET | /sync/versions/count | 获取版本数量 |

### 用户认证

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /sync/auth/login | 用户登录 |
| POST | /sync/auth/register | 用户注册 |
| POST | /sync/auth/change-password | 修改密码 |
| GET | /sync/auth/users | 获取用户列表 |
| DELETE | /sync/auth/users/{id} | 删除用户 |
| GET | /sync/auth/permissions | 获取用户权限 |
| POST | /sync/auth/permissions/grant | 授权 |
| POST | /sync/auth/permissions/revoke | 取消授权 |

---

## 3. 云端文件管理（115）/cloud/file

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /cloud/file/list | 获取 115 云端文件列表 |
| POST | /cloud/file/upload | 上传文件到 115 云端 |
| POST | /cloud/file/rename | 重命名云端文件/文件夹 |
| POST | /cloud/file/batch-rename | 批量重命名云端文件 |
| POST | /cloud/file/rollback-rename | 回滚单次云端重���名 |
| POST | /cloud/file/rollback-batch | 批量回滚云端重命名 |
| POST | /cloud/file/move | 移动云端文件/文件夹 |
| POST | /cloud/file/copy | 复制云端文件/文件夹 |
| POST | /cloud/file/delete | 删除云端文件/文件夹 |
| POST | /cloud/file/download | 下载云端文件（流式） |
| GET/POST | /cloud/file/download-url | 获取 115 文件短期直链下载地址（Windows 客户端直连下载使用） |
| GET | /cloud/file/search | 搜索云端文件 |

---

## 4. 云账号管理 /cloud-accounts

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /cloud-accounts | 获取云端账号列表 |
| POST | /cloud-accounts | 创建云端账号 |
| PUT | /cloud-accounts/{id} | 更新云端账号 |
| DELETE | /cloud-accounts/{id} | 删除云端账号 |

---

## 5. 对象存储 /storage

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /storage/accounts/{accountId}/list | 列出对象存储文件 |
| GET | /storage/accounts/{accountId}/head | 获取对象元信息 |
| GET | /storage/accounts/{accountId}/signed-url | 获取预签名下载 URL |
| GET | /storage/accounts/{accountId}/download | 下载对象（流式） |
| POST | /storage/accounts/{accountId}/upload | 上传文件到对象存储 |
| DELETE | /storage/accounts/{accountId} | 删除对象存储中的文件 |
| DELETE | /storage/accounts/{accountId}/prefix | 按前缀递归删除目录 |
| POST | /storage/accounts/{accountId}/move | 移动对象 |
| POST | /storage/accounts/{accountId}/rename | 重命名对象 |
| POST | /storage/transfer | 跨提供商转存文件 |

---

## 6. 百度网盘 /baidu-pan

### 账号管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /baidu-pan/account/uinfo | 获取百度网盘用户信息 |
| GET | /baidu-pan/account/quota | 获取容量信息 |

### 文件操作

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /baidu-pan/file/list | 获取文件列表 |
| GET | /baidu-pan/file/search | 搜索文件 |
| GET | /baidu-pan/file/listall | 递归获取文件列表 |
| GET | /baidu-pan/file/doclist | 获取文档列表 |
| GET | /baidu-pan/file/categoryinfo | 获取分类文件总数 |
| GET | /baidu-pan/file/categorylist | 获取分类文件列表 |
| GET | /baidu-pan/file/metas | 获取文件元信息（含下载链接） |
| POST | /baidu-pan/file/rename | 重命名文件/文件夹 |
| POST | /baidu-pan/file/move | 移动文件/文件夹 |
| POST | /baidu-pan/file/copy | 复制文件/文件夹 |
| POST | /baidu-pan/file/delete | 删除文件/文件夹 |
| POST | /baidu-pan/file/mkdir | 创建文件夹 |
| POST | /baidu-pan/file/download | 下载文件（流式） |
| POST | /baidu-pan/file/upload | 上传文件 |

---

## 7. 本地文件 /local/file

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /local/file/list | 获取本地文件/目录列表 |
| POST | /local/file/rename | 重命名本地文件/文件夹 |
| POST | /local/file/rollback-rename | 回滚单次重命名 |
| POST | /local/file/rollback-batch | 批量回滚重命名 |
| POST | /local/file/mkdir | 创建本地文件夹 |
| POST | /local/file/delete | 删除本地文件/文件夹 |
| POST | /local/file/move | 移动本地文件 |
| POST | /local/file/copy | 复制本地文件 |
| POST | /local/file/extract-videos | 提取视频文件 |
| POST | /local/file/rollback-extract-videos | 回滚提取视频操作 |

---

## 8. 历史记录 /history

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /history/unified | 获取统一历史记录（分页+筛选） |
| GET | /history | 获取同步历史记录（分页+筛选） |
| GET | /history/export | 导出历史记录为 CSV |
| GET | /history/stats/{taskId} | 获取指定任务统计信息 |
| GET | /history/unified/stats | 获取统一历史统计信息 |
| DELETE | /history/clear | 清空所有历史记录 |

`GET /history/unified` 查询参数：

| 参数 | 说明 |
|------|------|
| source | 记录来源：`SYNC`/`DUPLICATE`/`CLOUD`/`FILEMGMT`/`RECYCLE_BIN`/`VIDEO_STRM`/`EMBY`/`NOVEL_CRAWL`/`READER_SYNC` |
| taskId | 关联任务 ID（NOVEL_CRAWL 使用采集任务 ID） |
| operationType | 操作类型（见下方映射） |
| status | `SUCCESS`/`FAILED`/`SKIPPED` |
| page/size | 分页参数 |

**NOVEL_CRAWL 来源** 记录每次小说/章节抓取结果，操作类型：
- `CRAWL_ARTICLE` — 抓取整本小说
- `CRAWL_CHAPTER` — 抓取单个章节
- `CRAWL_SKIP_UNCHANGED` — 跳过未更新
- `CRAWL_FAILED` — 抓取失败

**READER_SYNC 来源** 记录每次 Reader 推送结果，操作类型：
- `AUTO_PUSH` — 自动推送
- `MANUAL_PUSH` — 手动推送
- `RETRY_PUSH` — 重试推送

历史记录每天凌晨 3 点自动清理 30 天前的数据。CSV 导出包含所有匹配记录的结构化字段。

---

## 9. Windows 客户端 /clients

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /clients/register | 注册或更新 Windows 客户端设备 |
| POST | /clients/{clientId}/heartbeat | 上报客户端心跳、版本和运行环境 |
| GET | /clients | 获取已注册客户端列表和在线状态 |
| POST | /clients/{clientId}/history | 上报客户端本机操作历史 |
| GET | /clients/{clientId}/history | 获取指定客户端最近 100 条本机操作历史 |
| POST | /clients/{clientId}/transfer-progress | 创建或更新客户端传输进度 |
| GET | /clients/{clientId}/transfer-progress | 获取指定客户端传输进度 |

`/clients/register` 请求示例：

```json
{
  "clientId": "windows-device-id",
  "name": "WHH-PC",
  "hostname": "WHH-PC",
  "os": "windows",
  "arch": "x86_64",
  "version": "0.1.0",
  "backendUrl": "http://<server-ip>:8080",
  "metadata": {"configPath": "...", "logPath": "..."}
}
```

客户端历史和传输进度只记录 Windows 客户端本机执行结果，用于区分客户端路径和服务器路径；后端仍不扫描、不删除、不写入客户端电脑文件系统。

Windows 客户端同步执行器通过 Tauri command 调用，不是后端 REST 接口：

| Command | 描述 |
|------|------|
| `previewClientSyncTask` | 使用客户端本机目录生成同步预览 |
| `startClientSyncTask` | 执行客户端同步任务 |
| `getClientSyncProgress` | 获取指定客户端同步任务进度 |
| `listClientSyncProgress` | 获取客户端本机运行中/暂停中的同步任务 |
| `pauseClientSyncTask` | 暂停客户端同步任务 |
| `resumeClientSyncTask` | 恢复客户端同步任务 |
| `cancelClientSyncTask` | 停止客户端同步任务 |
| `watchClientSyncTask` | 将启用的客户端同步任务托管到 Windows 客户端定时/实时执行器 |
| `unwatchClientSyncTask` | 取消客户端同步任务托管 |
| `listClientManagedSyncTasks` | 获取当前 Windows 客户端已托管的同步任务 ID |

---

## 10. 冲突管理 /conflicts

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /conflicts | 获取所有冲突文件 |
| GET | /conflicts/task/{taskId} | 获取指定任务的冲突文件 |
| GET | /conflicts/stats | 获取冲突统计信息 |
| POST | /conflicts/{conflictId}/resolve | 解决单个冲突 |
| POST | /conflicts/resolve/batch | 批量解决冲突 |
| POST | /conflicts/task/{taskId}/strategy | 更新任务冲突策略 |

---

## 11. 排重 /duplicates

### 任务管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /duplicates/tasks | 获取所有排重任务 |
| POST | /duplicates/tasks | 创建排重任务 |
| PUT | /duplicates/tasks/{taskId} | 更新排重任务 |
| DELETE | /duplicates/tasks/{taskId} | 删除排重任务 |
| POST | /duplicates/tasks/{taskId}/run | 启动排重扫描 |
| POST | /duplicates/tasks/{taskId}/pause | 暂停排重任务 |
| POST | /duplicates/tasks/{taskId}/resume | 恢复排重任务 |
| POST | /duplicates/tasks/{taskId}/schedule | 启用/禁用排重定时任务 |
| POST | /duplicates/scan | 开始扫描（无任务模式） |
| GET | /duplicates/progress | 获取扫描进度 |
| GET | /duplicates/status | 检查是否正在扫描 |

### 重复组处理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /duplicates/groups | 获取待处理的重复文件组 |
| GET | /duplicates/groups/count | 获取待处理重复组数量 |
| GET | /duplicates/groups/stats | 获取待处理重复组统计 |
| POST | /duplicates/groups/{groupId}/process | 处理重复组（保留/删除） |
| DELETE | /duplicates/groups/{groupId}/all | 删除组内所有文件 |
| POST | /duplicates/groups/batch-process | 批量处理重复组 |
| POST | /duplicates/groups/batch-delete | 跨组批量删除选中文件 |
| DELETE | /duplicates/groups/clear | 清空所有待处理重复组记录 |
| GET | /duplicates/stats/saved-space | 获取已释放空间大小 |
| POST | /duplicates/whitelist | 添加文件到排重白名单 |
| POST | /duplicates/blacklist | 添加文件到排重黑名单 |
| POST | /duplicates/blacklist/batch | 批量添加到排重黑名单 |
| GET | /duplicates/history | 获取排重历史记录 |

排重任务请求/响应支持 `executionMode` 字段：`SERVER` 表示由后端扫描本地路径，`CLIENT` 表示由 Windows 客户端 Rust command 扫描和处理客户端本机目录。`CLIENT` 任务不会被后端调度器扫描。

---

## 12. 视频STRM /video-strm

### 任务管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /video-strm/tasks | 获取所有 STRM 任务 |
| POST | /video-strm/tasks | 创建 STRM 任务 |
| PUT | /video-strm/tasks/{id} | 更新 STRM 任务 |
| DELETE | /video-strm/tasks/{id} | 删除 STRM 任务 |
| POST | /video-strm/tasks/{id}/run | 同步执行 STRM 任务 |
| POST | /video-strm/tasks/{id}/run-async | 异步执行 STRM 任务 |
| POST | /video-strm/tasks/{id}/pause | 暂停 STRM 任务 |
| POST | /video-strm/tasks/{id}/resume | 继续 STRM 任务 |
| GET | /video-strm/tasks/{id}/progress | 获取 STRM 任务进度 |
| GET | /video-strm/progress/running | 获取所有运行中的 STRM 进度 |

### 探测任务

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /video-strm/tasks/{id}/probe-run | 启动 STRM URL 有效性探测 |
| GET | /video-strm/tasks/{id}/probe-progress | 获取探测任务进度 |
| GET | /video-strm/probe-progress/running | 获取所有运行中的探测进度 |

### 映射管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /video-strm/mappings | 获取 STRM 文件映射列表 |
| POST | /video-strm/mappings/{id}/regenerate | 重新生成单个 STRM 文件 |
| DELETE | /video-strm/mappings/{id} | 删除 STRM 映射记录 |
| POST | /video-strm/mappings/{id}/delete-strm | 删除 STRM 物理文件 |
| POST | /video-strm/mappings/batch-flush | 立即刷新批量删除队列 |

### Emby 集成

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /video-strm/emby/test | 测试 Emby 连接 |
| POST | /video-strm/emby/refresh | 触发 STRM 关联的 Emby 刷新 |

**WebSocket 进度推送**: `/topic/emby-unscraped-progress`

---

## 13. Emby 工具 /emby

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /emby/test | 测试 Emby 连接 |
| GET | /emby/users | 获取 Emby 用户列表 |
| GET | /emby/libraries | 获取 Emby 媒体库列表 |
| POST | /emby/refresh | 触发 Emby 媒体库刷新 |
| GET | /emby/duplicates | 获取 Emby 重复媒体项 |
| POST | /emby/duplicates/delete | 删除 Emby 重复媒体项 |
| POST | /emby/scrape | 指定名称刮削单个媒体 |
| GET | /emby/scrape/tasks | 获取刮削任务列表 |
| GET | /emby/unscraped | 获取未刮削媒体列表 |
| POST | /emby/unscraped/start | 启动异步未刮削扫描 |
| POST | /emby/scrape/batch | 批量刮削媒体 |
| GET | /emby/name-path-check | 媒体名称与路径一致性校验 |
| GET | /emby/name-path-check/export | 导出名称路径校验结果（CSV） |

**WebSocket 进度推送**: `/topic/emby-unscraped-progress`



---

## 14. Emby 账号管理 /emby-accounts

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /emby-accounts | 获取 Emby 账号列表 |
| POST | /emby-accounts | 创建 Emby 账号 |
| PUT | /emby-accounts/{id} | 更新 Emby 账号 |
| DELETE | /emby-accounts/{id} | 删除 Emby 账号 |

---

## 15. Emby 媒体库映射 /emby-library-mappings

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /emby-library-mappings | 获取媒体库映射列表 |
| POST | /emby-library-mappings | 创建媒体库映射 |
| PUT | /emby-library-mappings/{id} | 更新媒体库映射 |
| DELETE | /emby-library-mappings/{id} | 删除媒体库映射 |

---

## 16. Webhook /webhook

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /webhook/emby | 接收 Emby Webhook 事件 |
| POST | /webhook/jellyfin | 接收 Jellyfin Webhook 事件 |
| GET | /webhook/url | 获取 Webhook 回调 URL |

---

## 17. 回收站 /recycle-bin

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /recycle-bin/list | 获取回收站文件列表 |
| POST | /recycle-bin/revert | 还原回收站文件/文件夹 |
| POST | /recycle-bin/delete | 删除回收站文件或清空回收站 |

---

## 18. 离线下载（115）/offline

### 任务管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /offline/quota | 获取 115 离线下载配额信息 |
| GET | /offline/tasks | 获取离线下载任务列表 |
| POST | /offline/tasks/urls | 添加 URL 离线下载任务，提交失败或部分失败时缓存失败链接 |
| POST | /offline/tasks/bt | 添加 BT 种子离线下载任务 |
| POST | /offline/tasks/delete | 删除离线下载任务 |
| POST | /offline/tasks/clear | 清空所有离线下载任务 |
| POST | /offline/torrent/upload-and-parse | 上传并解析 BT 种子文件 |

### 失败链接缓存

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /offline/cache | 分页获取待重提链接缓存 |
| GET | /offline/cache/count | 获取待重提链接数量 |
| POST | /offline/cache/{id}/retry | 手动重提单条缓存链接 |
| POST | /offline/cache/retry-all | 批量重提当前待处理缓存链接 |
| POST | /offline/cache/{id}/cancel | 取消单条缓存链接 |

---

## 19. 离线操作管理 /api/offline

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /api/offline/network/status | 获取网络状态 |
| POST | /api/offline/network/check | 手动检查网络状态 |
| POST | /api/offline/network/set | 手动设置网络状态（测试用） |
| GET | /api/offline/operations | 获取所有离线操作 |
| GET | /api/offline/operations/pending | 获取待执行的离线操作 |
| GET | /api/offline/operations/task/{taskId} | 获取指定任务的离线操作 |
| POST | /api/offline/operations/replay | 手动触发离线操作重放 |
| GET | /api/offline/operations/replay/progress | 获取重放进度 |
| POST | /api/offline/operations/{id}/cancel | 取消指定离线操作 |
| POST | /api/offline/operations/cleanup | 清理已完成的离线操作记录 |

---

## 20. qBittorrent /qbittorrent

### 账号管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /qbittorrent/accounts | 获取所有 qB 账号 |
| GET | /qbittorrent/accounts/{id} | 获取指定 qB 账号 |
| POST | /qbittorrent/accounts | 创建 qB 账号 |
| PUT | /qbittorrent/accounts/{id} | 更新 qB 账号 |
| DELETE | /qbittorrent/accounts/{id} | 删除 qB 账号 |
| POST | /qbittorrent/accounts/{id}/test | 测试 qB 连接 |

### 种子管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /qbittorrent/accounts/{id}/torrents | 获取种子列表 |
| GET | /qbittorrent/accounts/{accountId}/torrents/{hash} | 获取单个种子信息 |
| GET | /qbittorrent/accounts/{accountId}/torrents/{hash}/files | 获取种子文件列表 |
| POST | /qbittorrent/accounts/{id}/torrents | 通过 URL 添加种子 |
| POST | /qbittorrent/accounts/{id}/torrents/advanced | 高级方式添加种子 |
| POST | /qbittorrent/accounts/{id}/torrents/file | 通过文件上传添加种子 |
| DELETE | /qbittorrent/accounts/{accountId}/torrents/{hash} | 删除种子 |
| POST | /qbittorrent/accounts/{accountId}/torrents/{hash}/pause | 暂停种子 |
| POST | /qbittorrent/accounts/{accountId}/torrents/{hash}/resume | 恢复种子 |
| POST | /qbittorrent/accounts/{accountId}/torrents/{hash}/rename | 重命名种子 |
| POST | /qbittorrent/accounts/{accountId}/torrents/{hash}/priority | 设置文件优先级 |
| POST | /qbittorrent/ingest/torrents | 外部接入添加种子（需 API Key） |

### 排除词条

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /qbittorrent/accounts/{id}/excluded-terms | 获取排除词条列表 |
| GET | /qbittorrent/accounts/{id}/excluded-terms/export | 导出排除词条 |
| POST | /qbittorrent/accounts/{id}/excluded-terms | 添加排除词条 |
| DELETE | /qbittorrent/excluded-terms/{termId} | 删除排除词条 |
| POST | /qbittorrent/accounts/{id}/excluded-terms/import | 批量导入排除词条 |
| POST | /qbittorrent/accounts/{id}/process-excluded | 处理排除词条 |

### 传输设置

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /qbittorrent/accounts/{id}/transfer/limits | 获取传输速度限制 |
| POST | /qbittorrent/accounts/{id}/transfer/downloadLimit | 设置下载速度限制 |
| POST | /qbittorrent/accounts/{id}/transfer/uploadLimit | 设置上传速度限制 |
| POST | /qbittorrent/accounts/{id}/transfer/toggleSpeedLimitsMode | 切换速度限制模式 |
| GET | /qbittorrent/accounts/{id}/categories | 获取 qB 分类列表 |
| GET | /qbittorrent/accounts/{id}/preferences | 获取 qB 偏好设置 |
| POST | /qbittorrent/accounts/{id}/preferences | 保存 qB 偏好设置 |
| GET | /qbittorrent/accounts/{id}/logs/main | 获取 qB 主日志 |

---

## 21. 重命名规则 /rename-rules

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /rename-rules | 获取所有重命名规则 |
| GET | /rename-rules/{id} | 根据 ID 获取重命名规则 |
| POST | /rename-rules | 创建重命名规则 |
| PUT | /rename-rules/{id} | 更新重命名规则 |
| DELETE | /rename-rules/{id} | 删除重命名规则 |
| GET | /rename-rules/search | 搜索重命名规则 |

---

## 22. 文件传输进度 /api/transfer

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /api/transfer/resumable | 获取所有可恢复的传输记录 |
| GET | /api/transfer/task/{taskId} | 获取指定任务的传输进度 |
| POST | /api/transfer/{progressId}/pause | 暂停传输 |
| POST | /api/transfer/{progressId}/cancel | 取消传输 |
| POST | /api/transfer/cleanup | 清理历史传输记录 |

传输进度是运行态数据，默认存储在 Redis：`filesync:transfer:progress:{id}`、`filesync:transfer:sha1:{sha1}` 和 `filesync:transfer:upload:{uploadId}`。已完成和已取消的进度不再作为 PostgreSQL 主业务表保存，只保留历史/最终结果。

---

## 23. 缓存管理 /cache

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /cache/directories | 获取所有目录缓存 |
| POST | /cache/directories/refresh | 刷新指定目录缓存 |
| DELETE | /cache/directories | 清除所有目录缓存 |
| GET | /cache/directories/resolve | 解析目录路径为 ID |
| GET | /cache/cloud-directories | 实时获取云端目录列表 |
| GET | /cache/directory-info | 获取目录详细信息 |
| GET | /cache/directory-tree/status | 获取目录树缓存状态 |
| POST | /cache/directory-tree/refresh | 刷新目录树缓存 |
| DELETE | /cache/directory-tree | 清除目录树缓存 |

---

## 24. 文件监控 /api/file-watch

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /api/file-watch/metrics | 获取文件监控指标 |
| POST | /api/file-watch/metrics/reset | 重置监控统计计数器 |

---

## 25. 调度器 /scheduler

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /scheduler/status | 获取 Quartz 调度器状态及所有触发器信息 |

---

## 26. 日志流 /logs

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /logs/recent | 获取最近日志列表 |
| GET | /logs/ws-log | 获取日志列表（支持级别/关键词过滤） |
| GET | /logs/export | 导出日志文件 |
| GET | /logs/test | 推送测试日志 |

**WebSocket**: `/ws/logs`

---

## 27. 告警配置 /alert-configs

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /alert-configs | 获取所有告警配置 |
| POST | /alert-configs/{type} | 按类型创建告警配置 |
| PUT | /alert-configs/{type}/{id} | 更新告警配置 |
| DELETE | /alert-configs/{type}/{id} | 删除告警配置 |
| POST | /alert-configs/{type}/{id}/test | 测试告警配置连通性 |
| POST | /alert-configs/{type}/{id}/toggle | 启用/禁用告警配置 |

---

## 28. 邮件通知配置 /notification/email-config

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /notification/email-config | 获取邮件通知配置 |
| PUT | /notification/email-config | 保存邮件通知配置 |
| POST | /notification/email-config/test | 发送测试邮件 |

---

## 29. 机器人通知 /notification-robot

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /notification-robot | 获取所有机器人通知配置 |
| GET | /notification-robot/{id} | 根据 ID 获取机器人配置 |
| POST | /notification-robot | 创建机器人通知配置 |
| PUT | /notification-robot/{id} | 更新机器人通知配置 |
| DELETE | /notification-robot/{id} | 删除机器人通知配置 |
| POST | /notification-robot/{id}/test | 测试机器人通知 |
| POST | /notification-robot/send | 向所有启用机器人发送通知 |

---

## 30. Elasticsearch 配置 /elasticsearch-config

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /elasticsearch-config | 获取所有 ES 配置 |
| GET | /elasticsearch-config/{id} | 根据 ID 获取 ES 配置 |
| GET | /elasticsearch-config/active | 获取当前激活的 ES 配置 |
| GET | /elasticsearch-config/status | 获取 ES 日志服务状态 |
| POST | /elasticsearch-config | 创建 ES 配置 |
| PUT | /elasticsearch-config/{id} | 更新 ES 配置 |
| DELETE | /elasticsearch-config/{id} | 删除 ES 配置 |
| POST | /elasticsearch-config/{id}/activate | 激活 ES 配置 |
| POST | /elasticsearch-config/test | 测试 ES 连接 |
| POST | /elasticsearch-config/reload | 重新加载 ES 配置 |

---

## 31. STRM 重定向 /strm

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /strm/redirect/{mappingId} | 根据映射 ID 重定向到云端视频 URL |

---

## 32. WebDAV 服务 /webdav

### 协议端点

WebDAV 协议端点通过 `/webdav/**` 访问，支持 Basic Auth 认证。

| 方法 | 路径 | 描述 |
|------|------|------|
| OPTIONS | /webdav/** | 获取 WebDAV 支持的方法 |
| PROPFIND | /webdav/** | 浏览目录/文件属性 |
| GET / HEAD | /webdav/** | 下载文件 |
| PUT | /webdav/** | 上传文件 |
| MKCOL | /webdav/** | 创建目录 |
| DELETE | /webdav/** | 删除文件/目录 |
| MOVE | /webdav/** | 移动文件/目录 |
| COPY | /webdav/** | 复制文件/目录 |

### 资源映射

| 路径前缀 | 对应资源 |
|----------|----------|
| `/webdav/local/...` | 本地文件系统（`syncProperties.localBasePath`） |
| `/webdav/cloud115/...` | 115 网盘云端文件 |

### 服务器配置

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /webdav/config | 获取 WebDAV 服务器配置 |
| PUT | /webdav/config | 更新 WebDAV 服务器配置 |
| POST | /webdav/config/change-password | 修改 WebDAV 账号密码 |

---

## 33. 小说采集 /crawler

### 任务管理

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /crawler/tasks | 创建爬虫任务并投递 Redis Stream |
| GET | /crawler/tasks | 获取任务列表（站点/状态/分页） |
| GET | /crawler/tasks/{id} | 获取任务详情 |
| PUT | /crawler/tasks/{id} | 更新未运行/未排队的采集任务配置，并同步刷新 Quartz 调度 |
| POST | /crawler/tasks/{id}/retry | 重试失败任务；worker 会优先读取 Redis checkpoint，从最早失败详情点继续，已成功条目会跳过 |
| POST | /crawler/tasks/{id}/cancel | 取消待执行/运行中任务 |
| POST | /crawler/tasks/{id}/skip-verification | 当前任务处于等待验证时，手动跳过本次验证检测并继续解析 |
| GET | /crawler/tasks/{id}/logs | 获取任务内存日志 |

`POST /crawler/tasks` 请求字段：

| 字段 | 说明 |
|------|------|
| siteCode | 站点编码，当前支持 `uaa`、`sis001` |
| taskType | `CRAWL_LIST` 列表采集，`CRAWL_DETAIL` 详情页重采集 |
| startUrl | 起始地址；详情采集时传原帖 URL |
| maxPages | 最大页数；UAA/SIS001 列表采集配合 `options.fetchAllListPages=true` 时可传 `0` 表示全量分页 |
| filters | 站点筛选条件 |
| options | worker 运行选项，如浏览器 profile、重试次数、是否保存图片 |
| cronExpression | Quartz Cron 表达式；启用定时任务时必填，例如每小时整点 `0 0 * * * ?` |
| scheduleEnabled | 是否启用 Quartz 定时调度；创建任务时关闭则作为一次性任务投递队列 |

常用 `options`：

| 字段 | 说明 |
|------|------|
| browserProfileId | worker 使用的浏览器 Profile，例如 `uaa-main`、`sis001-main` |
| fetchAllListPages | UAA/SIS001 列表采集全量分页开关；开启时 `maxPages` 可传 `0` |
| skipUnchangedByListUpdatedAt | 列表采集增量开关；列表更新时间不晚于本地记录时跳过正文详情，`CRAWL_DETAIL` 不受影响 |
| forceRefreshExisting | 详情重爬时强制刷新已有文章或章节 |
| recrawlArticleId / recrawlChapterId | 前端整本或单章重爬时附带的本地记录标识，worker 用于把单章内容写回原章节 |
| cdpRecoveryEnabled | 是否启用 CDP 自动恢复，默认 `true` |
| cdpRecoveryMaxAttempts | 单任务最大 profile 重启次数，默认 `1`，`0` 表示禁用 |
| cdpRecoveryRestartWaitSeconds | stop 后 launch 前等待秒数，默认 `3` |
| cdpRecoveryBackoffSeconds | 单次恢复失败后的退避秒数，默认 `5` |

SIS001 列表采集示例：

```json
{
  "siteCode": "sis001",
  "taskType": "CRAWL_LIST",
  "startUrl": "https://sis001.com/forum/forum-322-1.html",
  "maxPages": 0,
  "filters": {
    "forumIds": ["322", "383", "334"],
    "includeSticky": false
  },
  "options": {
    "browserProfileId": "sis001-main",
    "retryMax": 5,
    "saveImages": true,
    "fetchAllListPages": true,
    "skipUnchangedByListUpdatedAt": true
  }
}
```

UAA 全量列表采集示例：

```json
{
  "siteCode": "uaa",
  "taskType": "CRAWL_LIST",
  "startUrl": "https://www.uaa.com/novel/list?sort=2",
  "maxPages": 0,
  "filters": {},
  "options": {
    "browserProfileId": "uaa-main",
    "retryMax": 5,
    "saveImages": true,
    "fetchAllListPages": true,
    "skipUnchangedByListUpdatedAt": true
  }
}
```

SIS001 指定帖子重采集示例：

```json
{
  "siteCode": "sis001",
  "taskType": "CRAWL_DETAIL",
  "startUrl": "https://sis001.com/forum/thread-12456267-1-1.html",
  "maxPages": 1,
  "filters": {},
  "options": {
    "browserProfileId": "sis001-main",
    "retryMax": 5,
    "saveImages": true
  }
}
```

SIS001 支持的 `filters.forumIds` 为 `322`、`383`、`334`；`filters.includeSticky=true` 时包含置顶帖。UAA 和 SIS001 都支持“列表页范围：全部/按上限”。全量模式下 worker 会沿分页链接持续发现列表页，并通过任务进度消息展示真实列表页页码和已发现数量。

列表更新时间增量抓取只用于 `CRAWL_LIST`。SIS001 使用列表页最后发表时间，UAA 使用列表页相对更新时间换算后的时间并同时比较最新章节标题；时间缺失、解析失败、本地无记录或本地 metadata 缺失时都会继续抓详情。worker 保存文章时会写入 `metadata.sourceUpdatedAt`、`metadata.sourceUpdatedText`、`metadata.sourceUpdatedKind`，UAA 还会写入 `metadata.sourceLatestChapterTitle`。

worker 保存文章时按 `siteCode + sourceId` 查找已有记录，因此对同一个帖子执行 `CRAWL_DETAIL` 会更新原小说正文和元数据。SIS001 解析会直接使用帖子中识别到的小说名归档，过滤作者资料、版主提醒、评分记录、相关主题、广告等论坛噪声，并在正文中保留分隔线、数字章节标题与正文之间的换行；已入库的旧错误正文需要重采集后才会更新。

worker 会在 Redis 中维护 `crawler:task:{taskId}:checkpoint`，保存发现到的详情列表、当前处理索引、成功条目和失败条目。任务中断后再次消费同一任务会从 `nextIndex` 恢复；失败任务调用重试接口后会从 checkpoint 中最早失败的详情索引继续，已成功的详情不会重复保存。删除任务会同步删除对应 checkpoint。

**人机验证与误判防护**：验证检测采用证据分级机制。强证据（Cloudflare/Turnstile iframe、challenge script、challenge form）触发自动验证；中证据（标题含验证 marker 且正文短）进入等待；弱证据（孤立"验证"词）不触发自动点击。适配器可声明 `normal_content_selectors`（如 UAA 的 `.chapter_box .article`），当这些正常页选择器存在时优先判定为正常页面；仅在同时存在明确验证控件与验证短文本时才继续当作验证页。自动验证只点击明确 challenge 容器内的控件（`.cb-lb`、`.cb-i`、`#challenge-stage`、`.cf-turnstile`），不再使用 `label`、`button[type='submit']`、`input[type='submit']` 等宽泛选择器。任务处于 `verification_required` 时，前端可调用 `/crawler/tasks/{id}/skip-verification` 将 phase 置为 `verification_skip_requested`，worker 轮询到后放行当前页面并上报 `verification_skipped`。

**正文采集异常恢复**：正文为空时先执行 `page.reload()` 并调用 `ensure_page_ready`，再重新等待正文选择器。第二次仍失败时才进入验证判断或标记失败。失败时保存诊断信息到 `data/diagnostics/`，包含 URL、标题、可见文本、截图和 HTML 摘要。

**人类行为模拟**：worker 在页面导航后随机移动鼠标和停顿，读取正文前模拟滚轮滑动。可通过环境变量控制开关和行为范围：

| 变量 | 默认值 | 说明 |
|------|--------|------|
| HUMAN_INTERACTION_ENABLED | true | 是否启用人类行为模拟 |
| HUMAN_INTERACTION_MAX_SCROLL | 800 | 最大滚动距离 |
| HUMAN_INTERACTION_MOVE_DELAY_MIN | 0.1 | 鼠标移动最短等待（秒） |
| HUMAN_INTERACTION_MOVE_DELAY_MAX | 0.5 | 鼠标移动最长等待（秒） |

**封面下载**：UAA 适配器在采集详情页时使用浏览器上下文下载封面图片，转换为 base64 编码后随正文一起入库。封面原始图片上限 5MB，超限或非图片类型时跳过，不影响正文保存。

worker 环境变量：

| 变量 | 默认值 | 说明 |
|------|--------|------|
| CRAWLER_UAA_CONTENT_READ_DELAY_SECONDS | 30 | UAA 逐章抓取正文前的基础等待秒数，0 表示关闭 |
| CRAWLER_UAA_CONTENT_READ_DELAY_JITTER_SECONDS | 2 | UAA 逐章抓取正文前等待时间的随机抖动秒数 |

### 配置管理

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /crawler/sites | 获取站点配置 |
| PUT | /crawler/sites/{code} | 更新站点配置 |
| GET | /crawler/proxies | 获取代理配置 |
| POST | /crawler/proxies | 新增或保存代理 |
| POST | /crawler/proxies/{id}/test | 提交代理测试占位 |
| GET | /crawler/browser-sessions | 获取浏览器会话列表 |
| GET | /crawler/session-bundles | 获取会话包列表 |
| POST | /crawler/session-bundles | 上传浏览器会话包 |
| POST | /crawler/session-bundles/{id}/revoke | 撤销会话包 |
| POST | /crawler/session-bundles/{id}/test | 提交会话测试占位 |

### 采集规则

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /crawler/rules/{type} | 获取规则列表，`type` 支持 `replace`（正文替换）和 `toc`（章节目录） |
| POST | /crawler/rules/{type} | 新增规则 |
| PUT | /crawler/rules/{type}/{id} | 更新规则 |
| DELETE | /crawler/rules/{type}/{id} | 删除规则 |
| POST | /crawler/rules/{type}/import | 导入规则 JSON 数组，覆盖当前类型规则 |
| GET | /crawler/rules/{type}/export | 导出当前类型规则 JSON |

`replace` 规则沿用 `exportReplaceRule.json` 字段，如 `name`、`isEnabled`、`pattern`、`replacement`、`order`、`scopeContent`。`toc` 规则沿用 `exportTxtTocRule.json` 字段，如 `name`、`enable`、`rule`、`example`、`serialNumber`。

会话包上传供 Tampermonkey/浏览器扩展主动调用，后端会加密保存 `payload`。油猴脚本只能同步页面可读取 Cookie；HttpOnly Cookie 需要浏览器扩展权限。

### Worker 回调

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /crawler/internal/tasks/{id}/heartbeat | worker 心跳 |
| POST | /crawler/internal/tasks/{id}/progress | 更新任务进度 |
| GET | /crawler/internal/session-bundles/active | worker 获取指定站点/profile 的解密会话包 |
| GET | /crawler/internal/articles/exists | worker 按 `siteCode + sourceId` 判断文章是否存在 |
| POST | /crawler/internal/articles/existing-source-ids | worker 批量查询已存在的 `sourceId`，用于列表阶段预过滤 |
| GET | /crawler/internal/articles/summary | worker 按 `siteCode + sourceId` 或 UAA `novelSourceId` 查询本地摘要、字数、章节摘要和 metadata |
| GET | /crawler/internal/rules/{type} | worker 获取最新正文替换或章节目录规则 |
| POST | /crawler/internal/articles | 保存或更新小说文章元数据和正文预览；无章节正文时会写入文章级分段 |
| POST | /crawler/internal/articles/chapters | worker 逐章保存或更新小说章节；超大章节会写入章节级分段 |
| POST | /crawler/internal/tasks/{id}/complete | 标记任务成功 |
| POST | /crawler/internal/tasks/{id}/fail | 标记任务失败 |

UAA worker 会先按父文章 `sourceId` 查询本地章节摘要：文章不存在时全量抓取；文章已存在时对比章节 `sourceId`，已有章节不请求正文、不覆盖内容，只抓取并写入新增章节。读取到新增单章正文后会调用 `/crawler/internal/articles/chapters` 立即落库；采集完成后再调用 `/crawler/internal/articles` 更新元数据、字数和正文预览。若文章元数据包含 `chaptersSavedIncrementally=true`，后端不会在最终文章保存时清空并重建章节表。`NovelChapterSaveRequest` 支持 `contentText`、`contentHtml`、`contentMarkdown`，超大正文会拆入 `novel_content_segment`。

SIS001 列表采集时，worker 会先按列表项批量查询本地已存在文章并过滤，再进入剩余详情页；`CRAWL_DETAIL` 仍保持逐条详情校验和重爬。

**WebSocket**: `/topic/crawler-progress/{taskId}`、`/topic/crawler-overview`

---

## 34. 小说库 /novels

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /novels | 小说列表/搜索（不扫描正文内容） |
| GET | /novels/{id} | 小说详情，默认不含整本正文，传 `?includeContent=true` 获取全文 |
| PUT | /novels/{id}/favorite | 收藏小说，幂等 |
| DELETE | /novels/{id}/favorite | 取消收藏，幂等 |
| GET | /novels/{id}/chapters | 章节摘要列表（不含正文），支持 `?page=&size=` 分页 |
| GET | /novels/{id}/chapters/{chapterId} | 单章正文，支持 `?applyContentRules=true` 临时应用正文替换规则 |
| POST | /novels/{id}/reparse | 基于已保存 HTML 重解析整本小说；有章节时逐章处理 |
| POST | /novels/{id}/reparse/preview | 预览整本重解析结果，不写库 |
| POST | /novels/{id}/chapters/{chapterId}/reparse | 基于已保存 HTML 重解析单章 |
| POST | /novels/{id}/chapters/{chapterId}/reparse/preview | 预览单章重解析结果，不写库 |
| POST | /novels/reparse/batch | 批量重解析多本小说 |
| GET | /novels/{id}/reading-progress | 获取当前用户在该小说的阅读进度 |
| PUT | /novels/{id}/reading-progress | 保存当前用户在该小说的阅读进度 |
| DELETE | /novels/{id}/reading-progress | 删除当前用户在该小说的阅读进度 |
| GET | /novels/reading-progress/recent | 获取最近阅读列表，支持 `?size=` |
| POST | /novels/{id}/recrawl | 创建整本小说重爬任务 |
| POST | /novels/{id}/chapters/{chapterId}/recrawl | 创建单章重爬任务 |
| GET | /novels/tags | 标签列表 |
| GET | /novels/categories | 分类列表 |
| GET | /novels/authors | 作者列表 |
| GET | /novels/forums | SIS001 版块列表 |
| DELETE | /novels/{id} | 删除单本小说，包含章节、正文分段和标签关联 |
| POST | /novels/batch-delete | 批量删除小说 |
| POST | /novels/import | 导入小说文件，支持 TXT/Markdown/JSON |
| POST | /novels/export | 创建导出任务，支持 TXT/MARKDOWN/HTML/JSON/EPUB |
| GET | /novels/export/{jobId} | 导出状态 |
| GET | /novels/export/{jobId}/download | 下载导出文件 |

`GET /novels/{id}` 默认只返回小说元数据（标题、作者、分类、标签、简介、封面、字数、章节数、最新章节摘要），不组装整本 `contentText/contentHtml/contentMarkdown`。需要整本正文时传 `?includeContent=true`，例如导出预览或整本阅读场景。封面优先返回 `coverBase64`（base64 data URL），无 base64 时回退 `coverUrl`。UAA 小说封面由 worker 在采集时下载并 base64 编码，原始图片超过 5MB 时跳过不入库。

`GET /novels/{id}/chapters` 不传分页参数时返回全部章节摘要；传 `page=0&size=200` 时按 `chapterNo` 升序分页，每页上限 500。摘要字段为 `id/articleId/sourceId/chapterNo/title/contentHash/sourceUrl`，不含正文。

`GET /novels/{id}/chapters/{chapterId}` 只返回单章正文。传 `applyContentRules=true` 时，后端会临时应用正文替换规则，并在响应中返回 `contentRulesApplied/contentRulesVersion/contentRulesWarnings`；该开关不修改 `contentText/contentHash`，不影响导出和 Reader 推送。

`GET /novels` 返回分页小说摘要，每条记录包含 `latestChapter` 字段（`id`、`articleId`、`sourceId`、`chapterNo`、`title`、`contentHash`、`sourceUrl`），用于小说库列表展示最新章节。传 `favorite=true` 时只返回当前用户收藏的小说；摘要和详情响应均包含 `favorite`、`favoritedAt`。当前未传用户时后端使用默认平台用户 `0`，可通过请求头 `X-User-Id` 或查询参数 `userId` 指定用户。

站内阅读页使用小说详情、章节目录、单章正文和阅读进度接口组合实现，不依赖外部 Reader 服务。前端路由为 `#/novels/{id}/read`，默认按当前章节连续滚动：当前章滚动到底部后自动加载下一章，顶部进度和目录高亮随可见章节更新。

阅读进度按 `userId + articleId` 保存。当前未传用户时后端使用默认平台用户 `0`，可通过请求头 `X-User-Id` 或查询参数 `userId` 指定用户。`PUT /novels/{id}/reading-progress` 请求体示例：

```json
{
  "chapterId": 2008,
  "chapterNo": 126,
  "progressPercent": 42.35,
  "paragraphIndex": 18,
  "paragraphOffset": 0,
  "contentHash": "abc123",
  "clientUpdatedAt": "2026-05-30T20:30:00"
}
```

响应字段包含 `articleId/articleTitle/author/coverUrl/chapterId/chapterNo/chapterTitle/progressPercent/paragraphIndex/paragraphOffset/contentHash/lastReadAt/updatedAt/finishedAt`。保存时后端会校验 `chapterId` 必须属于当前小说，`progressPercent` 限制在 0-100。

`POST /novels/batch-delete` 请求体示例：

```json
{"ids": [1, 2, 3]}
```

`POST /novels/import` 使用 `multipart/form-data` 上传一个或多个 `files`。TXT/Markdown 会从文件名或一级标题提取书名，并识别 `作者/分类/标签/原始地址/简介/正文` 等导出字段；正文中的常见章节标题会自动拆入章节表。JSON 支持单个或数组形式的 `NovelArticleSaveRequest`，可携带 `chapters` 逐章导入。

重爬接口会创建 `CRAWL_DETAIL` 任务并投递 worker。单章重爬会优先使用章节 `sourceUrl`，并通过任务 `options` 携带原小说和章节元数据，worker 保存时写回原章节。

重爬请求可携带 `cdpRecoveryEnabled/cdpRecoveryMaxAttempts/cdpRecoveryRestartWaitSeconds/cdpRecoveryBackoffSeconds`，后端会写入任务 `options`，Go worker 在初始 CDP 连接失败时按配置恢复 CloakBrowser Manager profile。该恢复只处理 CDP 连接类错误，不处理验证码、正文选择器缺失、代理认证失败等业务错误。

重解析接口只基于数据库已保存的 `contentHtml` 重新生成纯文本、Markdown、字数、hash 和正文分段，不访问原站、不创建 crawler 任务。请求字段：`source=HTML`、`applyReplaceRules`、`refreshMarkdown`、`refreshHtml`、`fallbackToText`、`publishReaderEvent`、`dryRun`。当 `contentHtml` 为空且 `fallbackToText=false` 时返回明确错误；Markdown 转换当前按纯文本降级并在 `warnings` 中说明。

预览接口强制 `dryRun=true` 且不发布 Reader 事件。批量接口请求体为 `articleIds` 加重解析参数，单项失败会以该项 `warnings` 返回，不阻断其他小说。

**EPUB 导出**：导出格式选择 `EPUB` 时，后端逐章流式写入 zip 结构，不构造整本字符串。EPUB 3 结构包含 `mimetype`（首条不压缩）、`META-INF/container.xml`、`OEBPS/content.opf`（metadata/manifest/spine）、`OEBPS/nav.xhtml`（目录导航）、`OEBPS/chapters/chapter-NNNN.xhtml`（每章独立 XHTML）、`OEBPS/styles/style.css`。如有封面 base64 会嵌入 `OEBPS/images/cover.*`。多本小说导出时每本为独立 `.epub`，打包为 zip 下载。

---

---

## 35. Reader 联动 /reader

本系统与 Reader 服务器版联动，支持配置 Reader 连接、导入书源、以及按小说维度推送书架。

### Reader 配置

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /reader/config | 获取 Reader 连接配置 |
| PUT | /reader/config | 保存 Reader 连接配置 |
| POST | /reader/config/test | 测试 Reader 连接 |
| POST | /reader/book-source/import | 导入/更新本系统书源到 Reader |
| GET | /reader/book-source/status | 获取书源导入状态 |

`PUT /reader/config` 请求字段：

| 字段 | 类型 | 说明 |
|------|------|------|
| enabled | bool | 是否启用 Reader 推送 |
| readerBaseUrl | string | Reader 服务地址，例如 `http://<server-ip>:8080` |
| apiPrefix | string | API 前缀，默认 `/reader3` |
| backendPublicBaseUrl | string | 本系统对 Reader 可访问的公网/局域网地址，用于生成书源 URL 和 `bookUrl` |
| bookSourceName | string | 书源名称，默认 `File Sync System 小说书源` |
| authMode | string | 鉴权模式：`NONE`/`BASIC`/`HEADER` |
| username | string | BASIC 鉴权用户名 |
| encryptedPassword | string | BASIC 鉴权密码（加密存储） |
| customHeader | string | HEADER 鉴权的自定义 Header 值 |
| autoPushNewNovel | bool | 新增小说自动推送 |
| autoPushChapterUpdate | bool | 章节更新自动推送 |
| autoImportBookSource | bool | 自动导入或更新本系统书源 |
| autoRetryMax | int | 失败自动重试最大次数 |

### Reader 同步

| 方法 | 路径 | 描述 |
|------|------|------|
| POST | /reader/sync/articles/{articleId} | 自动推送小说到 Reader（合并窗口内） |
| POST | /reader/sync/articles/{articleId}/manual | 手动推送小说，立即执行，跳过合并等待 |
| POST | /reader/sync/articles/manual-all | 异步提交小说库全部小说的手动推送 |
| POST | /reader/sync/articles/{articleId}/retry | 重试失败的推送 |
| GET | /reader/sync/articles/{articleId} | 获取单本小说的 Reader 同步状态 |
| GET | /reader/sync/status?articleIds=1,2,3 | 批量获取多本小说的 Reader 同步状态 |

**推送流程**：

1. 检查 Reader 书源是否存在，不存在或版本变化时自动调用 `/reader3/saveBookSource` 导入
2. 通过 `searchBookMulti` 使用本系统书源搜索目标小说
3. 将搜索结果中的书籍对象提交给 `saveBook` 加入书架
4. 刷新目录：调用 `getChapterList(refresh=1)` 触发 Reader 重新读取本系统 TOC

**同步状态字段** (`reader_sync_state` 表)：

| 字段 | 说明 |
|------|------|
| status | `NEVER_SYNCED`/`PENDING`/`SYNCING`/`SUCCESS`/`FAILED`/`PARTIAL_PENDING` |
| readerBookUrl | Reader 中书架的书籍 URL |
| lastSyncedChapterNo | 最近同步到的章节号 |
| lastSyncedAt | 最近一次成功同步时间 |
| retryCount | 失败重试次数 |
| errorMessage | 最近一次失败原因 |

**同步事件**：小说/章节保存成功后，事务提交后向 Redis Stream `reader:sync:events` 投递事件（`ARTICLE_CREATED`/`ARTICLE_UPDATED`/`CHAPTER_CREATED`/`CHAPTER_UPDATED`），同一小说 10-60 秒窗口内合并为一次推送。Redis 不可用时事件发布不会阻断小说保存。

**手动推送**：以小说为单位而非采集任务为单位，立即创建同步请求，不等待事件合并窗口。同一小说已有 `SYNCING` 状态时后端返回"正在推送"。全部推送接口会按当前小说库 ID 列表异步逐本推送，接口返回已提交数量。

**同步失败**：Reader 不可达不影响小说保存；失败事件进入指数退避重试（1 分钟/5 分钟/15 分钟/1 小时）；前端小说库列表显示推送状态并可手动重试。

---

## 36. Reader 书源公开端点 /public/reader

提供给 Reader 服务器版调用的书源接口。本系统书源的 `bookSourceUrl` 为 `{backendPublicBaseUrl}/api/public/reader`。

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /public/reader/search?keyword={key} | 书源 `searchUrl`，返回可搜索书籍列表 |
| GET | /public/reader/novels/{articleId}/info | 书籍详情，作为稳定 `bookUrl` |
| GET | /public/reader/novels/{articleId}/toc | 章节目录，作为稳定 `tocUrl` |
| GET | /public/reader/novels/{articleId}/chapters/{chapterId} | 章节正文，作为稳定章节 URL |
| GET | /public/reader/novels/{articleId}/cover | 封面地址，优先返回 base64 data URL |

### 书源规则 JSON 结构

本系统向 Reader 导入的书源规则如下（`POST /reader3/saveBookSource` 请求体）：

```json
{
  "bookSourceName": "File Sync System 小说书源",
  "bookSourceUrl": "{backendPublicBaseUrl}/api/public/reader",
  "bookSourceType": 0,
  "enabled": true,
  "searchUrl": "{backendPublicBaseUrl}/api/public/reader/search?keyword={{key}}",
  "ruleSearch": {
    "bookList": "$.data[*]",
    "name": "$.name",
    "author": "$.author",
    "kind": "$.kind",
    "intro": "$.intro",
    "latestChapterTitle": "$.latestChapterTitle",
    "bookUrl": "$.bookUrl",
    "coverUrl": "$.coverUrl"
  },
  "ruleBookInfo": {
    "name": "$.data.name",
    "author": "$.data.author",
    "kind": "$.data.kind",
    "intro": "$.data.intro",
    "latestChapterTitle": "$.data.latestChapterTitle",
    "tocUrl": "$.data.tocUrl",
    "coverUrl": "$.data.coverUrl"
  },
  "ruleToc": {
    "chapterList": "$.data[*]",
    "chapterName": "$.title",
    "chapterUrl": "$.url"
  },
  "ruleContent": {
    "content": "$.data.content"
  }
}
```

所有响应遵循 `{"success": true, "data": ...}` 格式，与 Reader 兼容。

---

## 37. 监控 /actuator

| 方法 | 路径 | 描述 |
|------|------|------|
| GET | /actuator/health | 健康检查 |
| GET | /actuator/info | 应用信息 |
| GET | /actuator/prometheus | Prometheus 指标 |
