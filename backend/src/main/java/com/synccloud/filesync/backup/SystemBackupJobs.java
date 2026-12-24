package com.synccloud.filesync.backup;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.storage.*;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.*;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static com.synccloud.filesync.backup.BackupCatalog.*;

@Service
@Slf4j
@RequiredArgsConstructor
class SystemBackupJobs {
    record Destination(String type, String accountRef, String prefix) {}
    record Plan(String id, String name, List<Selection> scope, String accountRef, String prefix,
                String cron, String zone, int retention, int retries, boolean enabled) {}
    record Remote(StorageProviderClient client, StorageAccount account) {}
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final PlatformTransactionManager transactions;
    private final BackupAccountResolver accounts;
    private final StorageClientFactory clients;
    private final BackupArchive archive;
    private final BackupRows rows;
    private final ExecutorService worker = new ThreadPoolExecutor(1, 2, 60, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(12), new ThreadPoolExecutor.AbortPolicy());
    private final Set<String> running = ConcurrentHashMap.newKeySet();
    private final BackupKeys keys;
    @Value("${backup.directory:.tmp/system-backups}") private Path directory;

    @PostConstruct void recoverInterruptedJobs() throws IOException {
        Files.createDirectories(directory);
        db.update("update backup_job set status='FAILED',detail='服务重启，请重新导出' where status in ('QUEUED','RUNNING')");
        // Import handles are in-memory and become invalid after restart.
        try (var paths = Files.newDirectoryStream(directory, "import-*.zip.enc")) {
            for (Path path : paths)
                if (path.getFileName().toString().matches("import-[a-f0-9-]{36}\\.zip\\.enc"))
                    Files.deleteIfExists(path);
        }
    }

    @PreDestroy void stop() { worker.shutdown(); }

    Path file(String id) throws IOException {
        Files.createDirectories(directory);
        return directory.resolve(UUID.fromString(id) + ".zip.enc");
    }

    Path importFile(String id) throws IOException {
        return file(id).resolveSibling("import-" + UUID.fromString(id) + ".zip.enc");
    }

    Remote remote(String ref) {
        var account = accounts.resolve(accounts.require(ref));
        return new Remote(clients.get(account.getProvider()), account);
    }

    String prefix(String raw) {
        String path = raw == null || raw.isBlank() ? "system-backups" : raw.trim();
        check(path.matches("[\\p{L}\\p{N}_. -]+(/[\\p{L}\\p{N}_. -]+)*") && !path.contains("..")
                && path.length() <= 400, "云端目录不合法");
        return path;
    }

    Object list(String ref, String path, String marker) throws Exception {
        var target = remote(ref);
        String directory = "/".equals(path) ? "" : prefix(path);
        String base = directory.isEmpty() ? "" : directory + "/";
        var page = target.client.list(target.account, base, "/", marker, 100);
        var items = new ArrayList<Map<String,Object>>();
        if (page.getObjects() != null) for (var item : page.getObjects()) {
            String raw = item.getKey();
            if (raw == null || raw.isBlank()) continue;
            boolean folder = item.getType() == StorageObjectType.DIRECTORY;
            String name = ObjectKeyUtil.extractNameFromKey(raw,folder);
            if (name.isBlank() || name.contains("..") || name.contains("\\")) continue;
            if (folder || name.endsWith(".zip.enc") || name.endsWith(".json"))
                items.add(Map.of("key",base + name,"name",name,"directory",folder,
                        "bytes",Objects.requireNonNullElse(item.getSize(),0L)));
        }
        return Map.of("items",items,"marker",Objects.toString(page.getNextMarker(),""));
    }

    InputStream download(String ref, String key) throws Exception {
        check(key != null && !key.contains("..") && !key.contains("\\") && !key.startsWith("/")
                && (key.endsWith(".zip.enc") || key.endsWith(".json")), "云端文件不合法");
        var target = remote(ref);
        return target.client.downloadStream(target.account,key);
    }

    List<Map<String,Object>> records(int page) {
        return db.queryForList("select * from backup_job order by created_ms desc limit 50 offset ?", page * 50);
    }

    Map<String,Object> job(String id) {
        return db.queryForMap("select * from backup_job where id=?",id);
    }

    Map<String,String> upload(String sourceId, String ref, String prefix) throws IOException {
        var source = job(sourceId);
        check("SUCCESS".equals(source.get("status")) && Files.isRegularFile(file(sourceId)), "本地备份已过期");
        return enqueue(Map.of(),new Destination("CLOUD",ref,prefix),null,source);
    }

    Map<String,String> submit(List<Selection> selections, Destination dest, Plan plan) throws IOException {
        return enqueue(scope(selections),dest,plan,null);
    }

    private Map<String,String> enqueue(Map<Part,Selection> selected, Destination dest, Plan plan,
                                       Map<String,Object> source) throws IOException {
        String password = source == null ? keys.current() : null;
        check(dest != null && ("LOCAL".equals(dest.type) || "CLOUD".equals(dest.type)), "请选择备份目标");
        boolean cloud = "CLOUD".equals(dest.type);
        String id = UUID.randomUUID().toString();
        String key = cloud ? prefix(dest.prefix) + "/" + (plan == null ? "" : plan.id + "/" +
                java.time.YearMonth.now().toString().replace("-","") + "/") + id + ".zip.enc" : null;
        if (cloud) accounts.require(dest.accountRef);
        if (plan != null) check(running.add(plan.id), "计划正在执行");
        try {
            db.update("insert into backup_job (id,plan_id,kind,status,summary,account_ref,remote_key,created_ms) values (?,?,?,'QUEUED',?,?,?,?)",
                    id,plan == null ? null : plan.id,dest.type,source != null ? source.get("summary") : String.join(", ",selected.keySet().stream().map(Part::label).toList()),
                    cloud ? dest.accountRef : null,key,System.currentTimeMillis());
            worker.execute(() -> {
                try {
                    db.update("update backup_job set status='RUNNING' where id=?",id);
                    Path output = file(id);
                    if (source != null) {
                        Files.copy(file(source.get("id").toString()),output);
                    } else {
                        TransactionTemplate snapshot = new TransactionTemplate(transactions);
                        snapshot.setReadOnly(true);
                        snapshot.setIsolationLevel(TransactionTemplate.ISOLATION_REPEATABLE_READ);
                        snapshot.executeWithoutResult(tx -> {
                            try {
                                archive.write(output,password,selected.keySet(),
                                        (p,sink) -> rows.export(p,selected.get(p),sink));
                            } catch (IOException ex) { throw new UncheckedIOException(ex); }
                        });
                    }
                    String hash = sha(Files.newInputStream(output));
                    if (source != null) check(hash.equals(source.get("digest")), "原始备份校验失败");
                    if (cloud) {
                        for (int attempt=0;;attempt++) {
                            try {
                                var target = remote(dest.accountRef);
                                target.client.uploadFile(target.account,output,key);
                                check(hash.equals(sha(download(dest.accountRef,key))), "云端文件校验失败");
                                break;
                            } catch (Exception ex) {
                                if (plan == null || attempt >= plan.retries) throw ex;
                                Thread.sleep(2000L << attempt);
                            }
                        }
                    }
                    db.update("update backup_job set status='SUCCESS',size_bytes=?,digest=? where id=?",Files.size(output),hash,id);
                    if (plan != null) retain(plan);
                } catch (Exception ex) {
                    String msg = ex instanceof IllegalArgumentException && ex.getMessage() != null
                            && ex.getMessage().startsWith("选择的记录") ? ex.getMessage() : "导出失败，请检查数据、磁盘及目标连接";
                    db.update("update backup_job set status='FAILED',detail=? where id=?",msg,id);
                    log.warn("Backup {} failed ({})", id, ex.getClass().getSimpleName());
                } finally {
                    if (plan != null) running.remove(plan.id);
                }
            });
        } catch (RuntimeException e) {
            if (plan != null) running.remove(plan.id);
            db.update("update backup_job set status='FAILED' where id=?",id);
            throw e;
        }
        return Map.of("jobId",id);
    }

    private String sha(InputStream stream) throws IOException {
        var hash = BackupArchive.digest();
        try (var in = new DigestInputStream(stream, hash)) { in.transferTo(OutputStream.nullOutputStream()); }
        return BackupArchive.hex(hash);
    }

    private void retain(Plan plan) {
        try {
            int kept = 0;
            String base = prefix(plan.prefix) + "/" + plan.id + "/";
            for (var old : db.queryForList("select id,remote_key,digest from backup_job where plan_id=? and account_ref=? and status='SUCCESS' order by created_ms desc",
                    plan.id, plan.accountRef)) {
                String key = old.get("remote_key").toString();
                if (!key.startsWith(base) || !key.endsWith("/" + old.get("id") + ".zip.enc") || ++kept <= plan.retention) continue;
                if (!sha(download(plan.accountRef,key)).equals(old.get("digest"))) continue;
                var target = remote(plan.accountRef);
                target.client.delete(target.account,List.of(key));
                db.update("update backup_job set status='EXPIRED' where id=?",old.get("id"));
            }
        } catch (Exception ex) { log.warn("计划 {} 清理失败",plan.id); }
    }

    private long next(Plan p) {
        var time = CronExpression.parse(p.cron).next(ZonedDateTime.now(ZoneId.of(p.zone)));
        check(time != null, "计划没有下次执行时间");
        return time.toInstant().toEpochMilli();
    }

    Object save(Plan p) throws IOException {
        scope(p.scope);
        check(p.name != null && !p.name.isBlank() && p.retention > 0 && p.retention <= 1000
                && p.retries >= 0 && p.retries <= 5, "计划参数不合法");
        if (p.enabled) keys.current();
        accounts.require(p.accountRef);
        String id = p.id == null ? UUID.randomUUID().toString() : UUID.fromString(p.id).toString();
        String sql = p.id == null ?
                "insert into backup_plan(name,scope_json,account_ref,prefix,cron_expression,zone_id,retention_count,retry_max,enabled,next_run,id) values (?,?,?,?,?,?,?,?,?,?,?)" :
                "update backup_plan set name=?,scope_json=?,account_ref=?,prefix=?,cron_expression=?,zone_id=?,retention_count=?,retry_max=?,enabled=?,next_run=? where id=?";
        check(db.update(sql,p.name,json.writeValueAsString(p.scope),p.accountRef,prefix(p.prefix),p.cron,p.zone,p.retention,p.retries,p.enabled,next(p),id)==1,
                "计划已不存在");
        return Map.of("id",id);
    }

    List<Plan> plans() {
        return db.query("select * from backup_plan order by name", (rs,n) -> {
            try {
                return new Plan(rs.getString("id"),rs.getString("name"),json.readValue(rs.getString("scope_json"),new TypeReference<List<Selection>>(){}),
                        rs.getString("account_ref"),rs.getString("prefix"),rs.getString("cron_expression"),rs.getString("zone_id"),
                        rs.getInt("retention_count"),rs.getInt("retry_max"),rs.getBoolean("enabled"));
            } catch (IOException ex) { throw new UncheckedIOException(ex); }
        });
    }

    Object remove(String id) {
        check(!running.contains(id), "请等待计划结束");
        return db.update("delete from backup_plan where id=?",id);
    }

    Object run(String id) throws IOException {
        Plan p = plans().stream().filter(x -> x.id.equals(id)).findFirst().orElseThrow();
        return submit(p.scope,new Destination("CLOUD",p.accountRef,p.prefix),p);
    }

    void expire(long cutoff) throws IOException {
        for (String id : db.queryForList("select id from backup_job where created_ms<? and status not in ('RUNNING','QUEUED')",String.class,cutoff)) {
            Files.deleteIfExists(file(id));
            db.update("update backup_job set status='EXPIRED' where id=? and status='SUCCESS' and kind='LOCAL'",id);
        }
    }

    @Scheduled(fixedDelay = 15000)
    void tick() {
        long now = System.currentTimeMillis();
        for (String id : db.queryForList("select id from backup_plan where enabled=true and next_run<=?",String.class,now)) {
            try {
                Plan plan = plans().stream().filter(p -> p.id.equals(id)).findFirst().orElseThrow();
                if (db.update("update backup_plan set next_run=? where id=? and enabled=true and next_run<=?",next(plan),id,now)==1)
                    run(id);
            } catch (Exception e) { log.warn("无法启动备份计划 {}",id); }
        }
    }
}
