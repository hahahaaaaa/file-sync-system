# File Sync System - 文件同步管理系统

<p align="center">
  <img src="https://img.shields.io/badge/Spring%20Boot-3.4.13-brightgreen" alt="Spring Boot">
  <img src="https://img.shields.io/badge/Vue-3.4-4FC08D" alt="Vue">
  <img src="https://img.shields.io/badge/Java-17-orange" alt="Java">
</p>

## 📖 项目简介

**File Sync System** 是一款面向 NAS 和个人网盘用户的文件同步与管理工具。你可以在同一个网页里管理本地文件、115 网盘、百度网盘和 WebDAV 等存储，设置定时同步、查找重复文件、创建离线下载任务。

项目还支持个人影音库和书库管理，可生成 STRM 文件接入 Emby，并提供小说与漫画采集、自动追更和在线阅读功能。

从[业务流程总览与操作索引](./md/业务流程总览与操作索引.md)按任务查找操作步骤、使用限制和异常处理方法。

## ✨ 核心功能

- **文件同步与管理**　在本地和多个网盘之间同步文件，批量整理并清理重复文件。
- **下载管理**　创建离线下载任务，查看下载进度。
- **影音管理**　将网盘视频接入 Emby，整理和更新媒体库。
- **小说与漫画**　支持作品采集、自动追更、章节整理与去重、插图阅读和跨设备进度同步。
- **备份与恢复**　支持将系统数据加密备份到本地或云端，预览差异后按需恢复。

## 🏗️ 技术架构

- **前端**　Vue 3 和 Element Plus 提供文件管理、任务监控和在线阅读界面。
- **后端**　基于 Java 17 和 Spring Boot，负责接入各类存储、处理文件和调度任务。
- **采集与阅读**　Go 采集服务负责抓取小说和漫画，Reader 规则引擎负责解析在线书源。
- **数据存储**　PostgreSQL 保存业务数据，Redis 管理采集队列并缓存任务进度。

## 📁 项目结构

```
file-sync-system/
├── pom.xml                      # 聚合 POM（modules: reader-engine, backend）
├── .dockerignore                # 后端镜像根 context 的裁剪规则
├── reader-engine/               # legado 规则解析内核（Kotlin/Java 混编库，无 Spring 依赖）
│   ├── pom.xml
│   ├── LICENSE                  # GPL-3.0，随源码用于溯源
│   ├── src/lib/                 # rhino / xmlpull 两个本地 jar
│   └── src/main/java/           # io.legado / me.ag2s / org.kxml2
├── backend/                     # 后端项目
│   ├── pom.xml                  # Maven 配置
│   ├── Dockerfile               # Docker 镜像
│   └── src/main/java/com/synccloud/filesync/
│       ├── FileSyncApplication.java    # 应用入口
│       ├── client/              # API 客户端（115、百度、qBittorrent）
│       ├── config/              # 配置类
│       ├── controller/          # REST 控制器
│       ├── service/             # 业务逻辑服务（100+）
│       ├── entity/              # JPA 实体类
│       ├── repository/          # 数据访问层
│       ├── storage/             # 云存储适配器
│       ├── scheduler/           # 定时任务
│       └── util/                # 工具类
│
├── frontend/                    # 前端项目
│   ├── package.json             # Node.js 依赖
│   ├── vite.config.js           # Vite 配置
│   ├── Dockerfile               # Docker 镜像
│   └── src/
│       ├── api/                 # API 模块
│       ├── components/          # Vue 组件
│       ├── views/               # 页面视图
│       ├── router/              # 路由配置
│       ├── stores/              # Pinia 状态管理
│       └── styles/              # 全局样式
│
├── crawler-worker-go/           # Go 小说和漫画采集服务
├── crawler-browser/             # CloakBrowser Manager 定制文件
├── crawler-x11-click/           # 可选的 X11 点击服务
├── .github/workflows/docker.yml # 构建并发布 Docker 镜像
├── docker-compose.yaml          # 从 GHCR 拉取项目镜像
├── docker-compose.runtime.yml   # 本地构建覆盖配置
├── prometheus.yml               # 监控配置
├── grafana-dashboard.json       # 仪表盘配置
└── README.md                    # 本文件
```

> Windows 客户端（`file-sync-desktop`）不在本仓库中，源码与发布仓库：<https://gitee.com/whhhahaha/file-download>。

## 🚀 部署概览

[配置说明](./md/配置说明.md) · [Reader 规则引擎](./md/Reader%20规则引擎.md) · [采集侧账号与凭据来源](./md/采集侧账号与凭据来源.md)

[GitHub Actions](./.github/workflows/docker.yml) 为后端、Go 采集服务和可选的 X11 点击服务构建 Linux amd64 镜像，并发布到 GitHub Container Registry。

[Docker Compose](./docker-compose.yaml) 默认使用 `latest`，也支持通过 `FSS_IMAGE_TAG` 固定到同一次构建的完整提交 SHA。前端独立部署。

[环境变量模板](./.env.example) 列出了部署配置。PostgreSQL 和 Silo 分别需要 `PG_PASSWORD` 和 `SILO_ROOT_PASSWORD`，已有数据卷应沿用原凭据。实际密码和密钥只保存在部署环境中。

## 📚 API 文档

完整的 API 接口文档请参见 [API.md](./API.md)

## 📊 监控指标

系统暴露以下监控端点：

| 端点 | 说明 |
|------|------|
| `/api/actuator/health` | 健康检查 |
| `/api/actuator/prometheus` | Prometheus 指标 |
| `/api/actuator/info` | 应用信息 |

reader 引擎指标（同一 Prometheus 端点暴露，面板见 `grafana-dashboard.json`）：

| 指标 | 说明 |
|------|------|
| `reader_engine_request_seconds{book_source_id,stage,outcome}` | search/info/toc/content 四阶段耗时与结果 |
| `reader_engine_cache_hit_total{level}` | L1 / L2 缓存命中数 |

## 🤝 贡献指南

欢迎提交 Issue 和 Pull Request！

## 📄 许可证

项目许可证见 [LICENSE](./LICENSE)，阅读引擎许可证见 [reader-engine/LICENSE](./reader-engine/LICENSE)。

## 🙏 致谢

- [Spring Boot](https://spring.io/projects/spring-boot)
- [Vue.js](https://vuejs.org/)
- [Element Plus](https://element-plus.org/)
- [115.com](https://115.com/)

---

<p align="center">
  Made with ❤️ by SyncCloud Team
</p>

