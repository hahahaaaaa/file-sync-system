# Reader 规则引擎（书源在线阅读）

新增 `reader-engine` 模块，把 legado 规则解析内核并入本仓库作为普通 Java 库（不启动独立服务）。
`backend` 单向依赖它，内核不反向依赖 `com.synccloud.*`。

- **职责分区**：现有 UAA / sis001 / Pixiv 抓取与阅读链路保持不变；reader 引擎只服务书源书
  （`siteCode=rule` 且该书源 `enabled_for_reader=true`），关闭开关即可回退到原链路。
- **构建**：仓库根聚合构建 `mvn -B package -DskipTests`；根 POM 在 `validate` 阶段安装
  `reader-engine/src/lib/` 的两个本地 jar。Docker 构建上下文已改为仓库根（`backend/Dockerfile`）。
- **书源**：`crawler_book_source` 规则字段全结构化并保留 `rule_json` 原始列；863 条书源 JSON
  与 10/50 条分层样本按约定放在仓库根 `.tmp/`（被 gitignore，不提交），
  导入 `POST /reader/book-sources/import` 幂等执行，导入后以数据库为唯一真源。
- **浏览器回退**：含 `webView=true` 的书源由 Go worker 新增的独立接口
  `POST /internal/browser/fetch` 用在线 CloakBrowser Profile 渲染，再把 HTML 交回规则解析；
  全局 Profile 在「站点设置 → 浏览器会话」选择，配置存 `reader_engine_config`。
- **迁移**：V12（书源 / 书架 / 引擎配置）、V13（`novel_chapter.audio_url`）、V14（RSS / 本地书），
  PostgreSQL并配 down 脚本。
- **安全**：Rhino 沙箱 5000 万指令上限 + ClassShutter + ajax 的 SSRF/内网拦截；新增内网接口不做鉴权，
  不要映射到宿主公网端口。
