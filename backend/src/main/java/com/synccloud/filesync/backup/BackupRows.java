package com.synccloud.filesync.backup;

import com.synccloud.filesync.service.CrawlerSecretService;
import com.synccloud.filesync.config.WebDavProperties;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.*;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;

import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import static com.synccloud.filesync.backup.BackupCatalog.*;

/** Only registry columns participate. Values are always JDBC parameters, including IDs. */
@Component
@RequiredArgsConstructor
class BackupRows {
    private final JdbcTemplate jdbc;
    private final CrawlerSecretService secrets;
    private final WebDavProperties webdav;
    private final Map<Part,Map<String,Integer>> schema = new ConcurrentHashMap<>();

    // WebDAV server settings are runtime properties, unlike WebDAV storage accounts.
    private Map<String,String> serverSettings() {
        Map<String,String> settings = new LinkedHashMap<>();
        settings.put("id","1");
        settings.put("username",webdav.getUsername());
        settings.put("password",webdav.getPassword());
        settings.put("enabled",Boolean.toString(webdav.isEnabled()));
        settings.put("range_requests_enabled",Boolean.toString(webdav.isRangeRequestsEnabled()));
        return settings;
    }

    private Map<String,Integer> fields(Part p) {
        return schema.computeIfAbsent(p, part -> jdbc.query("select * from " + part.table() + " where 1=0",
                (ResultSetExtractor<Map<String,Integer>>) rs -> {
                    Map<String,Integer> result = new LinkedHashMap<>();
                    ResultSetMetaData meta = rs.getMetaData();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        String name = meta.getColumnLabel(i).toLowerCase(Locale.ROOT);
                        if (part.columns().contains(name)) result.put(name, meta.getColumnType(i));
                    }
                    check(result.keySet().containsAll(part.match()) && result.containsKey(part.title()), "数据库结构与备份定义不一致 " + part.key());
                    return result;
                }));
    }

    private Object value(Part p, String column, String raw) {
        if (raw == null) return null;
        return switch (fields(p).get(column)) {
            case Types.BIGINT -> Long.valueOf(raw);
            case Types.TINYINT, Types.INTEGER, Types.SMALLINT -> Integer.valueOf(raw);
            case Types.BIT, Types.BOOLEAN -> Set.of("true", "1", "t").contains(raw);
            case Types.NUMERIC, Types.DECIMAL, Types.FLOAT, Types.DOUBLE, Types.REAL -> new java.math.BigDecimal(raw);
            case Types.DATE -> java.sql.Date.valueOf(raw);
            case Types.TIME -> Time.valueOf(raw);
            case Types.TIMESTAMP -> Timestamp.valueOf(raw);
            default -> raw;
        };
    }

    private Map<String,String> read(Part p, ResultSet rs) throws SQLException {
        Map<String,String> row = new LinkedHashMap<>();
        for (var field : fields(p).entrySet()) {
            String k = field.getKey();
            String v = switch (field.getValue()) {
                case Types.BIT, Types.BOOLEAN -> Boolean.toString(rs.getBoolean(k));
                case Types.TIMESTAMP -> Objects.toString(rs.getTimestamp(k), null);
                default -> rs.getString(k);
            };
            if (rs.wasNull()) v = null;
            if (v != null && k.startsWith("encrypted_")) v = secrets.decrypt(v);
            row.put(k, v);
        }
        return row;
    }

    private String select(Part p, String columns, Selection s, List<Object> args) {
        String sql = "select " + columns + " from " + p.table() + " where " + p.predicate();
        if (s != null && !s.all()) {
            for (String id : s.ids()) args.add(value(p, p.pk(), id));
            sql += " and " + p.pk() + " in (" + marks(args.size()) + ")";
        }
        return sql;
    }

    private String marks(int size) { return String.join(",", Collections.nCopies(size, "?")); }

    List<Map<String,String>> items(Part p, String term, int page) {
        if (p.table().equals("webdav_server"))
            return page == 0 ? List.of(Map.of("id","1","name","WebDAV 服务")) : List.of();
        String sql = select(p, p.pk() + "," + p.title(), null, List.of());
        List<Object> args = new ArrayList<>();
        if (!term.isBlank() && !p.pk().equals(p.title())) {
            sql += " and lower(" + p.title() + ") like ?";
            args.add("%" + term.toLowerCase(Locale.ROOT) + "%");
        }
        return jdbc.query(sql + " order by " + p.pk() + " limit 50 offset " + page * 50,
                (rs,i) -> Map.of("id", rs.getString(1), "name", Objects.toString(rs.getString(2), "")), args.toArray());
    }

    long count(Part p, Selection s) {
        if (p.table().equals("webdav_server")) {
            check(s.all() || List.of("1").equals(s.ids()), "WebDAV 配置不存在");
            return 1;
        }
        List<Object> args = new ArrayList<>();
        long count = jdbc.queryForObject(select(p, "count(*)", s, args), Long.class, args.toArray());
        check(s.all() || count == s.ids().size(), "记录已失效 " + p.key());
        return count;
    }

    void export(Part p, Selection s, Consumer<Map<String,String>> sink) {
        if (p.table().equals("webdav_server")) {
            count(p,s);
            sink.accept(serverSettings());
            return;
        }
        List<Object> args = new ArrayList<>();
        String sql = select(p, String.join(",", fields(p).keySet()), s, args) + " order by " + p.pk();
        long[] count = {0};
        jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setFetchSize(32);
            for (int i = 0; i < args.size(); i++) ps.setObject(i + 1, args.get(i));
            return ps;
        }, (RowCallbackHandler) rs -> {
            sink.accept(read(p, rs));
            count[0]++;
        });
        check(s.all() || count[0] == s.ids().size(), "选择的记录已变化 " + p.key());
    }

    private String where(Part p, Map<String,String> row, List<Object> args) {
        StringBuilder where = new StringBuilder(p.predicate());
        for (String k : p.match()) {
            where.append(" and ").append(k);
            if (row.get(k) == null) where.append(" is null");
            else {
                where.append("=?");
                args.add(value(p, k, row.get(k)));
            }
        }
        return where.toString();
    }

    List<Map<String,String>> match(Part p, Map<String,String> row) {
        if (p.table().equals("webdav_server")) {
            var settings = serverSettings();
            check("1".equals(row.get("id")) && row.keySet().equals(settings.keySet()), "WebDAV 配置格式不正确");
            return List.of(settings);
        }
        check(fields(p).keySet().equals(row.keySet()), "目标字段与备份不一致 " + p.key());
        List<Object> args = new ArrayList<>();
        String clause = where(p, row, args);
        return jdbc.query("select " + String.join(",", fields(p).keySet()) + " from " + p.table()
                + " where " + clause + " limit 2", (rs,i) -> read(p, rs), args.toArray());
    }

    boolean exists(Part p, String id) {
        return jdbc.queryForObject("select count(*) from " + p.table() + " where " + p.predicate()
                + " and " + p.pk() + "=?", Long.class, value(p, p.pk(), id)) == 1;
    }

    String provider(String table, String id) {
        check(table.equals("cloud_account") || table.equals("oauth_token"), "未知账户类型");
        var values = jdbc.queryForList("select provider from " + table + " where id=?",String.class,Long.valueOf(id));
        return values.isEmpty() ? null : values.get(0);
    }

    boolean oppositeFileRule(Map<String,String> row) {
        return jdbc.queryForObject("select count(*) from file_filter_list where scope='FILE' and list_type<>? and file_id=?",
                Long.class,row.get("list_type"),row.get("file_id")) > 0;
    }

    String write(Part p, Map<String,String> row, String existing) {
        if (p.table().equals("webdav_server")) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    webdav.setEnabled(false);
                    webdav.setUsername(row.get("username"));
                    webdav.setPassword(row.get("password"));
                    webdav.setRangeRequestsEnabled(Boolean.parseBoolean(row.get("range_requests_enabled")));
                }
            });
            return "1";
        }
        var columns = new ArrayList<String>();
        var args = new ArrayList<Object>();
        for (String k : fields(p).keySet()) {
            if (p.generated() && k.equals("id") || existing != null && (p.match().contains(k) || k.equals(p.pk()))) continue;
            String raw = row.get(k);
            if (raw != null && k.startsWith("encrypted_")) raw = secrets.encrypt(raw);
            args.add(value(p, k, raw));
            columns.add(k);
        }
        if (existing != null) {
            if (columns.isEmpty()) return existing;
            String sql = "update " + p.table() + " set " + String.join("=?,", columns) + "=? where " + where(p,row,args);
            check(jdbc.update(sql, args.toArray()) == 1, "目标已变化，请重新预览");
            return existing;
        }
        String sql = "insert into " + p.table() + " (" + String.join(",", columns) + ") values (" + marks(args.size()) + ")";
        if (!p.generated()) {
            jdbc.update(sql, args.toArray());
            return row.get(p.pk());
        }
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, new String[]{"id"});
            for (int i = 0; i < args.size(); i++) ps.setObject(i + 1, args.get(i));
            return ps;
        }, keys);
        return Objects.requireNonNull(keys.getKey()).toString();
    }
}
