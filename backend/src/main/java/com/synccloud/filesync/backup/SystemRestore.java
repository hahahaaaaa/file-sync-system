package com.synccloud.filesync.backup;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

import static com.synccloud.filesync.backup.BackupCatalog.*;

@Service
@RequiredArgsConstructor
class SystemRestore {
    private final BackupRows rows;
    private final BackupArchive archive;
    private final ObjectMapper json;

    record Options(List<Selection> scope, Map<String,String> bindings, Map<String,String> decisions) {}
    record Diff(String key, String name, String action, List<String> missing, List<String> changed) {}
    record Review(List<Diff> items, Map<String,Integer> totals, String fingerprint) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Review preview(Path file, String password, Options options) throws IOException {
        return process(file, password, options, false);
    }

    @Transactional(isolation = Isolation.SERIALIZABLE, rollbackFor = Exception.class)
    public Map<String,Integer> restore(Path file, String password, Options options, String fingerprint) throws IOException {
        Review fresh = process(file, password, options, false);
        check(fresh.fingerprint.equals(fingerprint), "目标数据已变化，请重新预览");
        check(!fresh.totals.containsKey("BLOCKED"), "请先解决阻塞项");
        return process(file, password, options, true).totals;
    }

    private Review process(Path file, String password, Options options, boolean commit) throws IOException {
        var selected = scope(options.scope);
        var context = new Context(options, commit);
        Map<Part, Set<String>> ids = new HashMap<>();
        selected.forEach((p,s) -> {
            if (!s.all()) ids.put(p, new HashSet<>(s.ids()));
        });
        var manifest = archive.read(file, password, (p,row) -> {
            if (!selected.containsKey(p)) return;
            String id = row.get(p.pk());
            if (ids.containsKey(p) && !ids.get(p).remove(id)) return;
            context.accept(p,row);
        });
        check(ids.values().stream().allMatch(Set::isEmpty) && selected.keySet().stream().allMatch(p ->
                manifest.modules().stream().anyMatch(m -> p.path().equals(m.path()))), "所选内容不在包内");
        return new Review(context.items, context.totals, BackupArchive.hex(context.hash));
    }

    private final class Context {
        final Options options;
        final boolean commit;
        final Map<String,String> resolved = new HashMap<>();
        final Map<String,String> providers = new HashMap<>();
        final Set<String> seen = new HashSet<>();
        final List<Diff> items = new ArrayList<>();
        final Map<String,Integer> totals = new LinkedHashMap<>();
        final MessageDigest hash = BackupArchive.digest();

        Context(Options options, boolean commit) {
            this.options = options;
            this.commit = commit;
        }

        void bind(Map<String,String> row, String field, String table, List<String> missing) {
            String old = row.get(field);
            if (old == null || old.isBlank()) return;
            String key = table + ":" + old;
            String target = resolved.get(key);
            if (target == null && options.bindings.containsKey(key)) {
                target = options.bindings.get(key);
                Part parent = PARTS.stream().filter(x -> x.table().equals(table)).findFirst().orElseThrow();
                if (!rows.exists(parent, target)) target = null;
            }
            if (target == null) missing.add(key);
            else row.put(field,target);
        }

        void accept(Part p, Map<String,String> row) {
            String original = row.get(p.pk());
            String key = p.key() + ":" + original;
            if (p.table().equals("novel_article_source") || p.table().equals("novel_chapter_source"))
                key += ":" + row.get("source_id") + ":" + row.getOrDefault("chapter_source_id", "");
            check(seen.add(key),"备份包含重复记录");
            String choice = options.decisions.getOrDefault(key, "KEEP");
            if ("SKIP".equals(choice)) {
                report(p, row, key, "SKIP", List.of(), List.of());
                return;
            }
            List<String> missing = new ArrayList<>();
            if (p.table().equals("file_filter_list")) {
                check("filters".equals(p.category()) ? "CRAWL".equals(row.get("scope"))
                        : "FILE".equals(row.get("scope")) && p.category().equalsIgnoreCase(row.get("list_type")), "名单作用域错误");
                if ("FILE".equals(row.get("scope")) && rows.oppositeFileRule(row))
                    missing.add("目标已有相反名单，请核实或跳过");
            }
            bind(row,"sync_task_id","sync_task",missing);
            bind(row,"task_id","sync_task",missing);
            bind(row,"user_id","sys_user",missing);
            bind(row,"article_id","novel_article",missing);
            bind(row,"chapter_id","novel_chapter",missing);
            bind(row,"merged_into_id","novel_chapter",missing);
            bind(row,"tag_id","novel_tag",missing);
            bind(row,"book_source_id","crawler_book_source",missing);
            bind(row,"emby_account_id","emby_account",missing);
            bind(row,"qbittorrent_account_id","qbittorrent_account",missing);
            if (p.table().equals("qbittorrent_excluded_term")) bind(row,"account_id","qbittorrent_account",missing);
            if ("SITE_DEFAULT".equals(row.get("proxy_mode")) || "NONE".equals(row.get("proxy_mode"))) row.put("proxy_id", null);
            bind(row,"proxy_id","crawler_proxy",missing);
            if ("SELECTED".equals(row.get("proxy_mode")) && row.get("proxy_id") == null) missing.add("缺少任务代理");
            String provider = row.get("cloud_account_type");
            String account = row.get("cloud_account_id");
            if (account != null && !account.isBlank() && !"0".equals(account)) {
                boolean oauth = "CLOUD115".equals(provider) || "BAIDU_PAN".equals(provider);
                if (p.table().equals("video_strm_task")) {
                    boolean cloud = resolved.containsKey("cloud_account:" + account)
                            || options.bindings.containsKey("cloud_account:" + account);
                    oauth = !cloud && (resolved.containsKey("oauth_token:" + account)
                            || options.bindings.containsKey("oauth_token:" + account));
                }
                String table = oauth ? "oauth_token" : "cloud_account";
                bind(row,"cloud_account_id",table,missing);
                if (oauth && provider != null && missing.isEmpty()) {
                    String actual = providers.get(table + ":" + account);
                    if (actual == null) actual = rows.provider(table,row.get("cloud_account_id"));
                    if (!provider.equals(actual)) missing.add("目标网盘类型不匹配");
                }
            }
            if (p.table().equals("backup_plan")) {
                BackupAccountRef ref = BackupAccountRef.decode(row.get("account_ref"));
                if (!"CLOUD115".equals(ref.provider())) {
                    var binding = new HashMap<String,String>();
                    binding.put("ref",ref.accountRef());
                    bind(binding,"ref",ref.source().equals(BackupAccountRef.SOURCE_CLOUD) ? "cloud_account" : "oauth_token",missing);
                    row.put("account_ref",new BackupAccountRef(ref.source(),ref.provider(),binding.get("ref"),null,true,null).encode());
                }
            }
            for (String path : List.of("local_path", "cloud_path", "output_base_path", "root_path", "download_path")) {
                if (row.containsKey(path) && options.bindings.containsKey(key + "/" + path))
                    row.put(path, options.bindings.get(key + "/" + path));
            }
            normalize(p,row);
            var matches = missing.isEmpty() ? rows.match(p,row) : List.<Map<String,String>>of();
            if (matches.size() > 1) missing.add("存在多个候选目标");
            if (p.table().equals("sys_user") && matches.isEmpty()) missing.add("请先创建同名用户");
            Map<String,String> existing = matches.size() == 1 ? matches.get(0) : null;
            String target = existing == null ? null : existing.get(p.pk());
            List<String> changed = new ArrayList<>();
            String action = "ADD";
            if (existing != null) {
                hash.update(json.valueToTree(existing).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                for (String k : row.keySet()) {
                    if (k.equals(p.pk()) || k.equals("created_at") || k.equals("updated_at")) continue;
                    if (!Objects.equals(row.get(k),existing.get(k))) changed.add(k);
                }
                action = changed.isEmpty() ? "SAME" : "KEEP";
                if (!changed.isEmpty() && ("UPDATE".equals(choice) || "REPLACE".equals(choice))) {
                    if (Set.of("RUNNING","SCANNING","ANALYZING","PENDING","PAUSED").contains(
                            Objects.toString(existing.get("status"), "")) || "true".equals(existing.get("schedule_enabled"))
                            || ("true".equals(existing.get("enabled")) && p.category().equals("tasks")))
                        missing.add("请先停止目标任务");
                    if (!"REPLACE".equals(choice)) {
                        for (String k : changed) if (sensitive(k)) row.put(k,existing.get(k));
                    }
                    action = "UPDATE";
                }
            }
            if (!missing.isEmpty()) action = "BLOCKED";
            if (commit) {
                check(!"BLOCKED".equals(action), "依赖已变化，恢复已回滚");
                if (action.equals("ADD") || action.equals("UPDATE")) {
                    if (p.table().equals("backup_plan") && target == null) row.put("id",UUID.randomUUID().toString());
                    target = rows.write(p,row,target);
                }
            }
            if (!"BLOCKED".equals(action)) {
                if (target == null) target = p.generated() ? "-" + (resolved.size() + 1) : original;
                resolved.put(p.table() + ":" + original,target);
                if (row.get("provider") != null) providers.put(p.table() + ":" + original,row.get("provider"));
            }
            report(p,row,key,action,missing,changed);
        }

        void report(Part p, Map<String,String> row, String key, String action, List<String> missing, List<String> changed) {
            totals.merge(action,1,Integer::sum);
            if (!commit) {
                Diff diff = new Diff(key,Objects.toString(row.get(p.title()),""),action,missing,changed);
                items.add(diff);
                hash.update(diff.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
        }
    }

    private boolean sensitive(String k) {
        return k.contains("password") || k.contains("secret") || k.contains("token") || k.contains("key")
                || k.contains("username") || k.contains("encrypted") || k.contains("header") || k.contains("webhook")
                || k.equals("client_id") || k.equals("expires_at") || k.equals("rule_json") || k.equals("source_json");
    }

    private void normalize(Part p, Map<String,String> row) {
        for (String k : List.of("schedule_enabled","real_time_sync","auto_refresh","realtime_watch_enabled",
                "webhook_enabled","probe_enabled","auto_process_excluded","emby_refresh_enabled","active"))
            if (row.containsKey(k)) row.put(k,"false");
        if (row.containsKey("enabled") && !Set.of("file_filter_list","crawler_rule","qbittorrent_excluded_term",
                "rate_limit_policy").contains(p.table())) row.put("enabled","false");
        switch (p.table()) {
            case "sync_task" -> row.put("status","CANCELLED");
            case "duplicate_task" -> row.put("status","IDLE");
            case "crawler_site_account" -> row.put("status","DISABLED");
            case "crawler_session_bundle" -> row.put("status","EXPIRED");
            case "backup_plan" -> row.put("next_run","0");
            case "crawler_task" -> {
                row.put("status","SUCCESS");
                row.put("phase","RESTORED");
                if (row.get("request_json") != null) {
                    try {
                        ObjectNode request = (ObjectNode)json.readTree(row.get("request_json"));
                        if (request.get("options") instanceof ObjectNode opts)
                            opts.remove(List.of("proxy","skipSourceIds"));
                        request.remove("proxyId");
                        if (row.get("proxy_id") != null) request.put("proxyId",Long.parseLong(row.get("proxy_id")));
                        row.put("request_json",request.toString());
                    } catch (Exception ex) { throw new IllegalArgumentException("采集计划格式错误"); }
                }
            }
            default -> { }
        }
    }
}
