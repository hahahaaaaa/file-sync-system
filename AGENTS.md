# Repository Guidelines

## Project Structure & Module Organization

This repository is split into a Spring Boot backend and a Vue frontend. Backend source lives in `backend/src/main/java/com/synccloud/filesync`, with REST controllers, services, repositories, storage adapters, schedulers, DTOs, and configuration under package-specific folders. Backend tests are in `backend/src/test/java`. Frontend source lives in `frontend/src`, organized into `api`, `components`, `composables`, `router`, `stores`, `styles`, `utils`, and `views`. The `115-api-docs/` directory contains reference documentation for 115 cloud drive APIs. Generated documentation belongs in `md/`. Docker, Prometheus, and Grafana configuration files are at the repository root.

## Build, Test, and Development Commands

Use Java 17 and Maven 3.9+ for backend work.

```powershell
cd backend
& 'D:\apache-maven-3.9.11\bin\mvn.cmd' compile 2>&1
& 'D:\apache-maven-3.9.11\bin\mvn.cmd' test 2>&1
& 'D:\apache-maven-3.9.11\bin\mvn.cmd' spring-boot:run 2>&1
& 'D:\apache-maven-3.9.11\bin\mvn.cmd' package -DskipTests 2>&1
```

On Windows/PowerShell, use `mvn.cmd` with `2>&1` when running backend Maven commands so stdout/stderr are captured in the current terminal. Do not use `D:\apache-maven-3.9.11\bin\mvn ...` for verification, because it can open a separate `cmd` window and hide compile/test errors from the agent. Treat the process exit code and captured output as the verification result.

Use Node.js 16+ for frontend work.

```powershell
cd frontend
npm install
npm run dev
npm run build
npm run preview
```

`docker-compose up -d` starts the full local stack.

## Documentation Output Rules

Generated documents, reports, export files, and planning notes must be placed under `md/`, with Chinese file names.

### 禁止行为

- ❌ 不要将文档输出到项目根目录
- ❌ 不要将文档输出到 `backend/`、`frontend/` 等业务代码目录
- ❌ 不要将文档输出到 `docs/` 目录

## Deployment

### 部署流程（Docker Compose）

```bash
# 1. 本地构建检查
cd backend
D:\apache-maven-3.9.11\bin\mvn package -DskipTests
cd ..

# 2. 上传 Docker Compose 与后端构建上下文到服务器 /file-sync-system
scp docker-compose.yaml root@<server-ip>:/file-sync-system/docker-compose.yaml
scp -r backend crawler-browser crawler-worker root@<server-ip>:/file-sync-system/

# 3. 使用 docker-compose.yaml 构建并启动后端依赖与后端服务
ssh root@<server-ip> "cd /file-sync-system && docker compose -f docker-compose.yaml up -d --build file-sync-postgres file-sync-redis file-sync-backend crawler-browser novel-crawler-worker"

# 4. 前端部署 - 上传构建产物到服务器
scp -r frontend/dist/* root@<server-ip>:/opt/1panel/www/sites/<server-ip>/index/
```

后端容器必须通过 `/file-sync-system/docker-compose.yaml` 启动，避免只替换 JAR 后遗漏 PostgreSQL、Redis、Quartz 表结构等运行依赖配置。Quartz 表由后端启动时通过 `QUARTZ_INITIALIZE_SCHEMA=always` 和幂等建表脚本自动补齐。

### 生产环境服务器

| 组件 | 路径/命令 | 说明 |
|------|----------|------|
| **前端部署目录** | `/opt/1panel/www/sites/<server-ip>/index` | 前端构建产物存放位置 |
| **后端部署目录** | `/file-sync-system` | `docker-compose.yaml` 与后端构建上下文存放位置 |
| **后端启动命令** | `cd /file-sync-system && docker compose -f docker-compose.yaml up -d --build file-sync-backend` | 部署后重新构建并启动后端容器 |
| **后端容器名** | `file-sync-system` | 由 compose 管理，不要单独替换 JAR |
| **PostgreSQL 容器名** | `file-sync-postgres` | 后端数据库服务 |
| **Redis 容器名** | `file-sync-redis` | 后端缓存与爬虫队列服务 |

## Coding Style & Naming Conventions

Backend code targets Java 17 and follows the Controller -> Service -> Repository pattern. Use Lombok `@RequiredArgsConstructor` with `final` dependencies. Name classes in `PascalCase`, methods and fields in `camelCase`, constants in `UPPER_SNAKE_CASE`, and packages in lowercase singular form. Return API results through the existing response and exception handling patterns.

Frontend code uses Vue 3 Composition API with `<script setup>`, Element Plus, Pinia, and Lucide icons. Keep API wrappers in `frontend/src/api`. Follow `DESIGN.md`: Geist typography, restrained black/white/gray palette, 6px buttons, 8px cards, and shadow-as-border styling.

## 14. 前端设计规范

前端开发必须严格遵循 [DESIGN.md](./DESIGN.md) 中定义的 Vercel Geist 设计系统。

## Testing Guidelines

Backend tests use JUnit 5 and Mockito. Name test classes `*Test` and give methods behavior-focused names such as `updateShouldNotOverwriteSecretWhenBlank`. Run all tests with `& 'D:\apache-maven-3.9.11\bin\mvn.cmd' test 2>&1`, or target one class or method with `& 'D:\apache-maven-3.9.11\bin\mvn.cmd' '-Dtest=CloudAccountServiceTest' test 2>&1` or `& 'D:\apache-maven-3.9.11\bin\mvn.cmd' '-Dtest=CloudAccountServiceTest#methodName' test 2>&1`. In PowerShell, quote `-Dtest=...` when it contains commas or `#`. No frontend test script is currently defined; validate frontend changes with `npm run build`.

## Commit & Pull Request Guidelines

Recent history uses short imperative summaries, usually in Chinese, with occasional prefixes like `feat:`. Keep commit subjects concise and specific, for example `feat: add sync pause support`; a short Chinese equivalent is also consistent with nearby commits. Pull requests should include a clear summary, linked issue or context, test/build results, screenshots for UI changes, and notes for configuration, database, or deployment impact.

## Feature Documentation Updates

When adding a new feature, update `README.md` and `API.md` after the implementation, tests, and UI/API changes are complete. Keep the feature description, usage notes, and API contract consistent with the delivered behavior.

## Security & Configuration Tips

Do not commit secrets, OAuth tokens, API keys, or production passwords. Prefer environment variables for database and cloud provider credentials. Review `backend/src/main/resources/application.yml` before changing defaults that affect MySQL, WebDAV, OAuth, or external storage providers.

## 15. 相关文档

- [README.md](./README.md) - 项目简介和快速开始
- [API.md](./API.md) - 完整 API 接口文档
- [DESIGN.md](./DESIGN.md) - UI 设计系统（基于 Vercel Geist 设计）
