package com.synccloud.filesync.backup;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.synccloud.filesync.backup.dto.RestoreSelection;
import com.synccloud.filesync.dto.ApiResponse;
import com.synccloud.filesync.reader.service.ReaderBackupService;
import lombok.RequiredArgsConstructor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import static com.synccloud.filesync.backup.BackupCatalog.*;

@RestController
@RequiredArgsConstructor
public class SystemBackupController {
    private static final String SESSION_COOKIE = "FSS_BACKUP_SESSION";
    private final SystemBackupJobs jobs;
    private final BackupRows rows;
    private final BackupArchive archive;
    private final SystemRestore restore;
    private final BackupAccountResolver accounts;
    private final ReaderBackupService legacy;
    private final BackupScheduleService legacySchedule;
    private final ObjectMapper json;
    private final BackupKeys keys;

    private record Upload(Path path, long expires, String legacyText) {}
    private record Preview(Upload upload, SystemRestore.Options options, String fingerprint,
                           RestoreSelection legacySelection, DiffIndex index) {}

    static class DiffIndex {
        final Map<String,Map<String,Integer>> totals = new LinkedHashMap<>();
        private final Map<String,List<SystemRestore.Diff>> groups = new LinkedHashMap<>();

        DiffIndex(List<SystemRestore.Diff> items) {
            for (var item : items) {
                int colon = item.key().indexOf(':');
                String key = colon < 0 ? item.key() : item.key().substring(0,colon);
                totals.computeIfAbsent(key, k -> new LinkedHashMap<>()).merge(item.action(),1,Integer::sum);
                groups.computeIfAbsent(key, k -> new ArrayList<>()).add(item);
            }
            groups.values().forEach(list -> list.sort(Comparator.comparing(d -> !"BLOCKED".equals(d.action()))));
        }

        List<SystemRestore.Diff> page(String key, int page) {
            if (key.isEmpty()) return groups.values().stream().flatMap(List::stream).skip(page*50L).limit(50).toList();
            var list = groups.getOrDefault(key,List.of());
            int start = Math.min(page*50,list.size());
            return list.subList(start, Math.min(start+50,list.size()));
        }
    }
    private final Map<String,Upload> uploads = new ConcurrentHashMap<>();
    private final Map<String,Preview> previews = new ConcurrentHashMap<>();
    private final Map<String,Object> completed = new ConcurrentHashMap<>();

    @PostMapping(value = "/backup", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> handle(@RequestHeader(value="X-Backup-Session", defaultValue="") String ticket,
                                    @CookieValue(value=SESSION_COOKIE, defaultValue="") String session,
                                    HttpServletRequest http,
                                    @RequestParam String request,
                                    @RequestParam(required=false) MultipartFile file) {
        try {
            JsonNode r = json.readTree(request);
            String action = r.path("action").asText();
            boolean browser = "browser".equals(ticket);
            if (browser && !"same-origin".equals(http.getHeader("Sec-Fetch-Site"))) {
                String origin = http.getHeader("Origin");
                if (origin == null || !(origin.equals("https://" + http.getHeader("Host"))
                        || origin.equals("http://" + http.getHeader("Host")))) throw new SecurityException();
            }
            if (!Set.of("KEY_STATUS","SET_KEY","UNLOCK").contains(action)) {
                if (!browser) keys.require(ticket);
                else if (!action.equals("LOCK") && !keys.hasSession(session)) throw new SecurityException();
            }
            String id = r.path("id").asText();
            String password = r.path("password").asText("");
            if (password.isEmpty() && Set.of("IMPORT","PREVIEW","RESTORE").contains(action)) password = keys.current();
            int page = r.path("page").asInt();
            check(page >= 0 && page < 1000000, "页码不合法");
            check(file == null || action.equals("IMPORT"), "只有导入可上传文件");
            if (action.equals("DOWNLOAD")) return download(id);
            Object result = switch (action) {
                case "KEY_STATUS" -> browser
                        ? Map.of("configured",keys.configured(),"unlocked",keys.hasSession(session))
                        : Map.of("configured",keys.configured());
                case "SET_KEY" -> keys.save(r.path("currentKey").asText(""),r.path("newKey").asText(""));
                case "UNLOCK" -> keys.unlock(r.path("currentKey").asText(""));
                case "LOCK" -> { keys.lock(browser ? session : ticket); yield true; }
                case "UPLOAD" -> jobs.upload(id,r.path("accountRef").asText(),r.path("prefix").asText());
                case "MODULES" -> PARTS.stream().map(p -> Map.of("module",p.module(),"category",p.category(),
                        "label",p.label(),"content",p.content(),"selectable",!Set.of("sources","origins").contains(p.category()))).toList();
                case "ITEMS" -> rows.items(PARTS.stream().filter(p -> p.key().equals(r.path("key").asText()))
                        .findFirst().orElseThrow(), r.path("term").asText(""),page);
                case "ESTIMATE" -> {
                    Map<String,Long> counts = new LinkedHashMap<>();
                    scope(selections(r)).forEach((p,s) -> counts.put(p.key(),rows.count(p,s)));
                    yield counts;
                }
                case "ACCOUNTS" -> accounts.listAllEnabled().stream().map(a ->
                        Map.of("value",a.encode(),"label",a.displayName() + " · " + a.provider())).toList();
                case "REMOTE" -> jobs.list(r.path("accountRef").asText(),r.path("prefix").asText(),r.path("marker").asText(null));
                case "EXPORT" -> jobs.submit(selections(r),json.treeToValue(r.get("destination"),SystemBackupJobs.Destination.class),null);
                case "JOB" -> jobs.job(id);
                case "RECORDS" -> jobs.records(page);
                case "IMPORT" -> upload(file,r,password);
                case "PREVIEW" -> preview(r,password);
                case "DIFF" -> current(r).index.page(r.path("key").asText(),page);
                case "RESTORE" -> apply(r,password);
                case "PLANS" -> jobs.plans();
                case "LEGACY_PLAN" -> {
                    if (r.has("enabled")) {
                        var change = json.createObjectNode().put("enabled",r.path("enabled").asBoolean());
                        legacySchedule.save(json.treeToValue(change,com.synccloud.filesync.backup.dto.BackupScheduleView.class));
                    }
                    var view = legacySchedule.view();
                    yield Map.of("configured",view.accountRef()!=null,"enabled",Boolean.TRUE.equals(view.enabled()),
                            "cron",view.cronExpression(),"prefix",view.prefix());
                }
                case "SAVE_PLAN" -> jobs.save(json.treeToValue(r.get("plan"),SystemBackupJobs.Plan.class));
                case "DELETE_PLAN" -> jobs.remove(id);
                case "RUN_PLAN" -> jobs.run(id);
                default -> throw new IllegalArgumentException("未知备份操作");
            };
            var response = ResponseEntity.ok().cacheControl(CacheControl.noStore());
            if (browser && Set.of("SET_KEY","UNLOCK","LOCK").contains(action)) {
                boolean logout = action.equals("LOCK");
                String idValue = logout ? "" : keys.startSession((String)((Map<?,?>)result).get("ticket"), session);
                var cookie = ResponseCookie.from(SESSION_COOKIE, idValue)
                        .path(http.getContextPath() + "/backup").httpOnly(true).sameSite("Strict")
                        .secure(http.isSecure() || "https".equalsIgnoreCase(http.getHeader("X-Forwarded-Proto"))
                                || Objects.toString(http.getHeader("Origin"), "").startsWith("https://"));
                if (logout) cookie.maxAge(0);
                response.header(HttpHeaders.SET_COOKIE, cookie.build().toString());
                if (!logout) result = Map.of("configured",true,"unlocked",true);
            }
            return response.body(ApiResponse.success(result));
        } catch (SecurityException ex) {
            return ResponseEntity.status(403).body(ApiResponse.error("备份密钥不正确或操作已过期，请重新验证"));
        } catch (IllegalArgumentException ex) {
            String message = ex.getClass() == IllegalArgumentException.class && ex.getCause() == null
                    ? ex.getMessage() : "请检查备份参数";
            return ResponseEntity.badRequest().body(ApiResponse.error(message));
        } catch (IOException ex) {
            return ResponseEntity.unprocessableEntity().body(ApiResponse.error("请检查恢复口令、文件格式、版本及完整性"));
        } catch (Exception ex) {
            return ResponseEntity.status(409).body(ApiResponse.error("操作未完成，请检查记录、依赖、计划配置和云端连接"));
        }
    }

    private List<Selection> selections(JsonNode r) {
        return json.convertValue(r.get("scope"), new TypeReference<List<Selection>>(){});
    }

    private ResponseEntity<?> download(String id) throws Exception {
        var record = jobs.job(id);
        check("SUCCESS".equals(record.get("status")), "该备份不可下载");
        Path path = jobs.file(id);
        boolean local = Files.isRegularFile(path);
        check(local || record.get("remote_key") != null, "本地备份已到期");
        InputStream stream = local ? Files.newInputStream(path) : jobs.download(
                record.get("account_ref").toString(),record.get("remote_key").toString());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=" + id + ".zip.enc")
                .contentType(MediaType.APPLICATION_OCTET_STREAM).body(new InputStreamResource(stream));
    }

    private Object upload(MultipartFile file, JsonNode r, String password) throws Exception {
        check((file != null) != r.hasNonNull("remoteKey"), "请提供一个文件或云端引用");
        String id = UUID.randomUUID().toString();
        long expires = System.currentTimeMillis() + 3600000L;
        Path path = jobs.importFile(id);
        try (var in = new BufferedInputStream(file != null ? file.getInputStream() :
                jobs.download(r.path("accountRef").asText(),r.get("remoteKey").asText()))) {
            in.mark(4);
            boolean encrypted = in.read() == 'F';
            in.reset();
            if (!encrypted) {
                byte[] data = in.readNBytes(32 * 1024 * 1024);
                check(in.read() < 0, "旧格式包超过 32 MiB");
                String raw = new String(data, StandardCharsets.UTF_8);
                JsonNode root = json.readTree(raw);
                check(root.isArray() || (root.isObject() && root.path("version").asInt(1) <= 3
                        && "fss-reader-backup".equals(root.path("format").asText("fss-reader-backup"))
                        && LEGACY.keySet().stream().anyMatch(root::has)), "不支持的旧包");
                var diff = legacy.preview(raw);
                List<String> keys = root.isArray() ? List.of("bookSources") :
                        LEGACY.keySet().stream().filter(root::has).toList();
                uploads.put(id,new Upload(null,expires,raw));
                return Map.of("importId",id,"legacy",true,"modules",keys.stream().map(k ->
                        Map.of("module","LEGACY","category",k,"label",LEGACY.get(k),
                                "count",diff.diffs().containsKey(k) ? Objects.requireNonNullElse(diff.diffs().get(k).inPackage(),1) : 0)).toList());
            }
            try (OutputStream out = Files.newOutputStream(path,StandardOpenOption.CREATE_NEW)) {
                byte[] buf = new byte[65536];
                long size = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    check((size += n) <= 2L * 1024 * 1024 * 1024,"导入包超过 2 GiB");
                    out.write(buf,0,n);
                }
            }
            var manifest = archive.read(path,password,(p,row) -> {});
            uploads.put(id,new Upload(path,expires,null));
            return Map.of("importId",id,"modules",manifest.modules(),"createdAt",manifest.createdAt());
        } finally {
            if (!uploads.containsKey(id)) Files.deleteIfExists(path);
        }
    }

    private static final Map<String,String> LEGACY = Map.of("bookSources","旧书源","rssSources","旧订阅",
            "shelf","旧书架","engineConfig","旧引擎配置","crawlerRules","旧采集规则");

    private Object preview(JsonNode r,String password) throws IOException {
        Upload upload = uploads.get(r.path("importId").asText());
        check(upload != null && upload.expires > System.currentTimeMillis(),"导入已过期");
        String id = UUID.randomUUID().toString();
        if (upload.legacyText != null) {
            Map<String,RestoreSelection.Category> categories = new HashMap<>();
            var diffs = legacy.preview(upload.legacyText).diffs();
            List<SystemRestore.Diff> items = new ArrayList<>();
            for (var s : selections(r)) {
                check("LEGACY".equals(s.module()) && LEGACY.containsKey(s.category()) && s.all(),"旧包仅支持按类别合并");
                categories.put(s.category(),new RestoreSelection.Category("MERGE",null,null,null));
                var diff = diffs.get(s.category());
                items.add(new SystemRestore.Diff(s.key(),LEGACY.get(s.category()),"MERGE",List.of(),
                        diff == null ? List.of() : List.of("新增 " + diff.newToLocal(),"冲突 " + diff.conflicts())));
            }
            check(!categories.isEmpty(),"请选择恢复范围");
            return register(id,upload,null,new SystemRestore.Review(items,Map.of("MERGE",items.size()),""),new RestoreSelection(categories));
        }
        var type = new TypeReference<Map<String,String>>(){};
        var options = new SystemRestore.Options(selections(r),r.has("bindings") ? json.convertValue(r.get("bindings"),type) : Map.of(),
                r.has("decisions") ? json.convertValue(r.get("decisions"),type) : Map.of());
        var review = restore.preview(upload.path,password,options);
        return register(id,upload,options,review,null);
    }

    private synchronized Object register(String id, Upload upload, SystemRestore.Options options,
                                        SystemRestore.Review review, RestoreSelection legacySelection) {
        var index = new DiffIndex(review.items());
        // Keep only the latest pending snapshot per import. Completed requests remain idempotent.
        previews.entrySet().removeIf(e -> e.getValue().upload == upload && !completed.containsKey(e.getKey()));
        previews.put(id,new Preview(upload,options,review.fingerprint(),legacySelection,index));
        return Map.of("previewId",id,"totals",review.totals(),"categories",index.totals);
    }

    private Preview current(JsonNode r) {
        Preview p = previews.get(r.path("previewId").asText());
        check(p != null && p.upload.expires > System.currentTimeMillis(),"预览已过期，请重新导入");
        return p;
    }

    private synchronized Object apply(JsonNode r,String password) throws IOException {
        Preview p = current(r);
        String id = r.get("previewId").asText();
        check(r.path("confirmed").asBoolean(false),"请确认恢复范围");
        if (completed.containsKey(id)) return completed.get(id);
        Object result = p.legacySelection == null
                ? restore.restore(p.upload.path,password,p.options,p.fingerprint)
                : legacy.restore(p.upload.legacyText,p.legacySelection).applied();
        completed.put(id,result);
        return result;
    }

    @Scheduled(fixedDelay = 600000)
    void expire() throws IOException {
        long now = System.currentTimeMillis();
        previews.entrySet().removeIf(e -> e.getValue().upload.expires < now);
        completed.keySet().removeIf(id -> !previews.containsKey(id));
        for (var entry : uploads.entrySet()) if (entry.getValue().expires < now) {
            if (entry.getValue().path != null) Files.deleteIfExists(entry.getValue().path);
            uploads.remove(entry.getKey());
        }
        jobs.expire(now - 86400000L);
    }
}
