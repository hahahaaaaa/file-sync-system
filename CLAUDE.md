# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## 语言要求

始终使用**中文**回复用户。


## 存放地址

```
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
## Commands

### Backend (run from `backend/`)

```bash
# Build (skip tests)
D:\apache-maven-3.9.11\bin\mvn clean package -DskipTests

# Run application
D:\apache-maven-3.9.11\bin\mvn spring-boot:run
# or: java -jar target/file-sync-system-1.0.0-SNAPSHOT.jar

# Run all tests
D:\apache-maven-3.9.11\bin\mvn test

# Run a single test class or method
D:\apache-maven-3.9.11\bin\mvn test -Dtest=CloudAccountServiceTest
D:\apache-maven-3.9.11\bin\mvn test -Dtest=CloudAccountServiceTest#updateShouldNotOverwriteSecretWhenBlank
```

Maven: `D:\apache-maven-3.9.11\bin\mvn` · Java 17: `C:\Users\Administrator\.jdks\ms-17.0.17\bin`

### Frontend (run from `frontend/`)

```bash
npm install
npm run dev      # dev server on http://localhost:5173
npm run build    # production build to dist/
```

Dev proxy: `/api` and `/ws` → `http://localhost:8080` (configured in `vite.config.js`).

### Full Stack (Docker)

```bash
docker-compose up -d
# Services: backend :8080, frontend :80, Prometheus :9090, Grafana :3000 (admin/admin123)
# Health: GET /api/actuator/health
```

## Architecture

This is a full-stack file synchronization platform. The backend syncs files between local disk and cloud storage providers; the frontend is a Vue 3 SPA that manages sync tasks, deduplication, video library generation, and Emby media server integration.

```
Frontend (Vue 3 SPA, port 5173)
  └─ Vite proxy /api/* and /ws/* ──► Backend (Spring Boot, port 8080, context path /api)
                                          │
                              Controller → Service → Repository
                                          │
                              Storage Abstraction Layer
                          (StorageProvider enum + StorageProviderClient interface)
                                          │
                    ┌─────────────────────┼──────────────────────┐
               JPA/MySQL             Cloud APIs              Object Storage
            (22 entities,          (115, Baidu Pan,       (Aliyun OSS, Tencent
          Quartz job tables)        Emby, qBittorrent)      COS, AWS S3)
```

### Storage Abstraction (`backend/src/main/java/.../storage/`)

- `StorageProvider` enum: `CLOUD115`, `BAIDU_PAN`, `ALIYUN_OSS`, `TENCENT_COS`, `AWS_S3`
- `StorageProviderClient` interface: `list`, `head`, `downloadStream`, `uploadFile`, `uploadStream`, `delete`, `copy`, `signedDownloadUrl`
- `StorageClientFactory`: resolves enum → implementation at runtime
- Implementations in `storage/impl/`: `AliyunOssStorageClient`, `AwsS3StorageClient`, `Cloud115StorageClient`, `TencentCosStorageClient`

### Service Layer Domains (`backend/src/main/java/.../service/`)

| Domain | Key Services |
|--------|-------------|
| **Sync** | `FileSyncService` (core engine), `CrossProviderTransferService`, `ChunkedTransferService`, `ResumableUploadService` |
| **VideoStrm** | `VideoStrmService`, `VideoStrmProbeRunnerService`, `VideoStrmFileWatchService` |
| **Emby** | `EmbyClient`, `EmbyToolsService`, `EmbyRefreshService`, `EmbyScrapeQueueService` |
| **Duplicate** | `DuplicateDetectorService`, `DuplicateSchedulerService` |
| **Caching** | `DirectoryCacheService` (Caffeine, 24h TTL), `DirectoryTreeCacheService`, `UrlCacheService` |
| **Reliability** | `RateLimitService` (circuit breaker for 115 API), `OfflineOperationService` (queues ops for replay) |

External API clients (`client/` package): `Cloud115ApiClient`, `BaiduPanApiClient`, `QBittorrentApiClient`.

### Schedulers (`backend/src/main/java/.../scheduler/`)

Quartz JDBC job store (10 threads). `SyncSchedulerService`, `DuplicateSchedulerService`, `VideoStrmSchedulerService` manage job lifecycle. Some tasks are also triggered by file-watch events (`@EnableScheduling` + `@Async`).

### WebSocket

Real-time log streaming and progress updates via STOMP over SockJS. Endpoints: `/ws/logs`, `/topic/emby-unscraped-progress`. Config: `config/WebSocketConfig.java`. Services: `LogStreamService`, `VideoStrmProgressService`.

### Database

Switched via `database.type` config property: `h2` (dev/default), `sqlite`, or `mysql` (prod default: `localhost:3306/filesync`). JPA `ddl-auto: update`. Quartz uses JDBC job store tables.

### Key Configuration Properties (`application.yml`)

- `sync.*` → `SyncProperties`: local base path, sync direction, file-watch settings
- `video-strm.*` → `VideoStrmProperties`: output root, concurrency, Emby integration, rate limits
- `cloud115.*` → `Cloud115Properties`: OAuth tokens, API endpoints
- `duplicate.*` → `DuplicateProperties`: detection strategies (by-name, by-size, by-code, by-sha1)
- `ES_ENABLED=false` disables optional Elasticsearch history logging

### Frontend Structure (`frontend/src/`)

- `api/request.js` — Axios instance with base URL and interceptors; 26 domain API modules in `api/`
- `views/` — 13 page-level components (Dashboard, SyncTasks, Duplicates, VideoStrm, EmbyTools, Settings, etc.)
- `stores/` — Pinia global state
- `router/index.js` — hash-history routing, 13 routes

## Code Patterns

### Backend: Constructor Injection via Lombok

```java
@Slf4j
@Service
@RequiredArgsConstructor
public class SomeService {
    private final SomeRepository repo;
    private final OtherService other;
}
```

### Backend: Controller Response Shape

All controllers return `ApiResponse<T>`. Custom exceptions extend `BusinessException` and are handled by `GlobalExceptionHandler` (`@RestControllerAdvice`), which returns `ApiResponse.error()`.

```java
@Slf4j @RestController @RequestMapping("/sync")
@RequiredArgsConstructor
public class SyncController {
    @GetMapping("/tasks")
    public ApiResponse<List<SyncTask>> getAllTasks() {
        return ApiResponse.success(fileSyncService.getAllTasks());
    }
}
```

### Backend: Entity Pattern

```java
@Data @Entity @Table(name = "sync_task")
@NoArgsConstructor @AllArgsConstructor @Builder
public class SyncTask {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
}
```

### Backend: Tests (JUnit 5 + Mockito, no Spring context)

```java
@ExtendWith(MockitoExtension.class)
public class SomeServiceTest {
    @Mock SomeRepository repo;
    @InjectMocks SomeService service;
    @Captor ArgumentCaptor<SomeEntity> captor;
}
```

### Frontend: Component Pattern

```vue
<script setup>
import { ref, onMounted } from 'vue'
import { someApi } from '@/api/someModule'

const data = ref([])
onMounted(async () => { data.value = await someApi.list() })
</script>

<style lang="scss" scoped></style>
```

### Frontend: API Module Pattern

```javascript
import request from './request'
export const someApi = {
  list: (params) => request.get('/some-endpoint', { params }),
  create: (data) => request.post('/some-endpoint', data),
  update: (id, data) => request.put(`/some-endpoint/${id}`, data),
  delete: (id) => request.delete(`/some-endpoint/${id}`),
}
```
