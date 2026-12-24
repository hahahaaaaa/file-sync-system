# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Build & Run Commands

```bash
# Build
mvn clean package -DskipTests

# Run (from project root containing pom.xml)
java -jar target/file-sync-system-1.0.0-SNAPSHOT.jar

# Or with Maven
mvn spring-boot:run

# Run single test
mvn test -Dtest=ClassName#methodName
```

Docker build is at `Dockerfile` in the backend directory (multi-stage build with eclipse-temurin:17).

## Architecture

### Storage Abstraction Layer
The project uses a **pluggable storage provider architecture** (`storage/` package):
- `StorageProvider` enum: CLOUD115, BAIDU_PAN, ALIYUN_OSS, TENCENT_COS, AWS_S3
- `StorageProviderClient` interface: defines list, head, downloadStream, uploadFile, uploadStream, delete, copy, signedDownloadUrl operations
- `StorageClientFactory`: resolves provider to client implementation via `@Service` injection
- Implementations in `storage/impl/`: AliyunOssStorageClient, AwsS3StorageClient, Cloud115StorageClient, TencentCosStorageClient

### Service Layer Organization
Services in `service/` are organized by domain:
- **Sync**: FileSyncService (core sync engine), CrossProviderTransferService, ChunkedTransferService, ResumableUploadService
- **VideoStrm**: VideoStrmService, VideoStrmProbeRunnerService, VideoStrmProbeSchedulerService, VideoStrmFileWatchService
- **Emby**: EmbyClient, EmbyToolsService, EmbyRefreshService, EmbyScrapeQueueService
- **Duplicate**: DuplicateDetectorService, DuplicateSchedulerService
- **Cloud APIs**: Cloud115ApiClient, BaiduPanApiClient, QBittorrentApiClient (in `client/` package)
- **Caching**: DirectoryCacheService, DirectoryTreeCacheService, UrlCacheService

### Scheduler
Quartz-based scheduled jobs in `scheduler/`:
- SyncSchedulerService, DuplicateSchedulerService, VideoStrmSchedulerService
- Jobs are triggered via `@Scheduled` annotations and Quartz job details

### WebSocket
Real-time progress via WebSocket (`LogStreamService`, `VideoStrmProgressService`). WebSocket config in `config/WebSocketConfig.java`.

### Entity/Repository Pattern
JPA entities in `entity/` (CloudAccount, SyncTask, VideoStrmTask, DuplicateGroup, etc.) with Spring Data JPA repositories in `repository/`.

### API Context
REST API base path: `/api` (configured in `application.yml`)

### Key Configuration Properties
Configuration classes in `config/`:
- `SyncProperties`: local-base-path, sync direction, file-watch settings
- `VideoStrmProperties`: output-root, concurrency, Emby settings, rate limits
- `Cloud115Properties`: OAuth tokens, API endpoints
- `DuplicateProperties`: detection strategies (by-name, by-size, by-code, by-sha1)

### Database
PostgreSQL is the only supported database. Flyway loads migrations from `db/migration/postgres`. JPA uses `ddl-auto: validate`.

### External Integrations
- **115 Cloud**: OAuth authentication, file sync
- **Baidu Pan**: OAuth authentication, file operations
- **Emby**: Media library scanning and webhook-based scrape triggers
- **QBittorrent**: Torrent file watching and notification
- **Elasticsearch**: Optional history sync logging (`ES_ENABLED` config)
- **Object Storage**: Aliyun OSS, Tencent COS, AWS S3 as sync targets
