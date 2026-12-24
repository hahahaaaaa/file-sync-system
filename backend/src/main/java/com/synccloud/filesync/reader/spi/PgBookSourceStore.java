package com.synccloud.filesync.reader.spi;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.synccloud.filesync.reader.dto.BookSourceDTO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** G17: 从 crawler_book_source 读取，Caffeine 缓存 60s，改书源后 60s 内生效。 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class PgBookSourceStore implements BookSourceStore {

    private static final String COLUMNS = "id, book_source_url, name, book_source_group, book_source_type, "
            + "enabled, enabled_for_reader, "
            + "status, last_error, version, search_url, explore_url, rule_search, rule_book_info, rule_toc, "
            + "rule_content, header, login_url, book_url_pattern, concurrent_rate, rule_json, updated_at";

    private static final RowMapper<BookSourceRecord> MAPPER = (rs, i) -> BookSourceRecord.builder()
            .id(rs.getLong("id"))
            .bookSourceUrl(rs.getString("book_source_url"))
            .name(rs.getString("name"))
            .bookSourceGroup(rs.getString("book_source_group"))
            .bookSourceType(rs.getString("book_source_type"))
            .enabled(rs.getBoolean("enabled"))
            .enabledForReader(rs.getBoolean("enabled_for_reader"))
            .status(rs.getString("status"))
            .lastError(rs.getString("last_error"))
            .version(rs.getLong("version"))
            .searchUrl(rs.getString("search_url"))
            .exploreUrl(rs.getString("explore_url"))
            .ruleSearch(rs.getString("rule_search"))
            .ruleBookInfo(rs.getString("rule_book_info"))
            .ruleToc(rs.getString("rule_toc"))
            .ruleContent(rs.getString("rule_content"))
            .header(rs.getString("header"))
            .loginUrl(rs.getString("login_url"))
            .bookUrlPattern(rs.getString("book_url_pattern"))
            .concurrentRate(rs.getString("concurrent_rate"))
            .ruleJson(rs.getString("rule_json"))
            .updatedAt(rs.getTimestamp("updated_at") == null ? null : rs.getTimestamp("updated_at").toString())
            .build();

    private final JdbcTemplate jdbcTemplate;
    private final ReaderCacheStore cacheStore;

    private final Cache<String, BookSourceRecord> byUrl = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(60)).maximumSize(2000).build();
    private final Cache<Long, BookSourceRecord> byId = Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofSeconds(60)).maximumSize(2000).build();

    @Override
    public Optional<BookSourceRecord> findByUrl(String bookSourceUrl) {
        if (bookSourceUrl == null || bookSourceUrl.isBlank()) return Optional.empty();
        BookSourceRecord cached = byUrl.getIfPresent(bookSourceUrl);
        if (cached != null) return Optional.of(cached);
        List<BookSourceRecord> rows = jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM crawler_book_source WHERE book_source_url = ?", MAPPER, bookSourceUrl);
        if (rows.isEmpty()) return Optional.empty();
        BookSourceRecord record = rows.get(0);
        byUrl.put(bookSourceUrl, record);
        byId.put(record.getId(), record);
        return Optional.of(record);
    }

    @Override
    public Optional<BookSourceRecord> findById(Long id) {
        if (id == null) return Optional.empty();
        BookSourceRecord cached = byId.getIfPresent(id);
        if (cached != null) return Optional.of(cached);
        List<BookSourceRecord> rows = jdbcTemplate.query(
                "SELECT " + COLUMNS + " FROM crawler_book_source WHERE id = ?", MAPPER, id);
        if (rows.isEmpty()) return Optional.empty();
        BookSourceRecord record = rows.get(0);
        byId.put(id, record);
        byUrl.put(record.getBookSourceUrl(), record);
        return Optional.of(record);
    }

    /**
     * 单一开关口径：只看 enabled。enabled_for_reader 仅作为兼容镜像列存在，
     * 所有写入处都保证两列同值，避免出现「书源启用但引擎没启用」的第二种状态。
     */
    @Override
    public List<BookSourceRecord> listEnabledForReader() {
        return jdbcTemplate.query("SELECT " + COLUMNS
                + " FROM crawler_book_source WHERE enabled = TRUE"
                + " ORDER BY id", MAPPER);
    }

    @Override
    public List<BookSourceRecord> listAll() {
        return jdbcTemplate.query("SELECT " + COLUMNS + " FROM crawler_book_source ORDER BY id", MAPPER);
    }

    @Override
    public int upsertAll(List<BookSourceRecord> records) {
        int inserted = 0;
        for (BookSourceRecord r : records) {
            if (r.getBookSourceUrl() == null || r.getBookSourceUrl().isBlank()) continue;
            List<Long> ids = jdbcTemplate.queryForList(
                    "SELECT id FROM crawler_book_source WHERE book_source_url = ?", Long.class, r.getBookSourceUrl());
            Object[] p = params(r);
            if (ids.isEmpty()) {
                jdbcTemplate.update("INSERT INTO crawler_book_source (book_source_url, name, book_source_group, "
                        + "book_source_type, "
                        + "enabled, enabled_for_reader, status, last_error, version, search_url, explore_url, "
                        + "rule_search, rule_book_info, rule_toc, rule_content, header, login_url, "
                        + "book_url_pattern, concurrent_rate, rule_json) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", p);
                inserted++;
            } else {
                // version 保持恒定（不作为开关或导入计数器）；最后一列是 WHERE id
                boolean enabled = Boolean.TRUE.equals(r.getEnabled());
                Object[] update = {
                        r.getName(), r.getBookSourceGroup(), r.getBookSourceType(),
                        enabled, enabled, r.getStatus(), r.getLastError(),
                        r.getSearchUrl(), r.getExploreUrl(), r.getRuleSearch(), r.getRuleBookInfo(),
                        r.getRuleToc(), r.getRuleContent(), r.getHeader(), r.getLoginUrl(),
                        r.getBookUrlPattern(), r.getConcurrentRate(), r.getRuleJson(), ids.get(0)
                };
                jdbcTemplate.update("UPDATE crawler_book_source SET name=?, book_source_group=?, "
                        + "book_source_type=?, enabled=?, "
                        + "enabled_for_reader=?, status=?, last_error=?, search_url=?, explore_url=?, "
                        + "rule_search=?, rule_book_info=?, rule_toc=?, rule_content=?, header=?, login_url=?, "
                        + "book_url_pattern=?, concurrent_rate=?, rule_json=? WHERE id=?", update);
            }
        }
        invalidate();
        log.info("书源导入完成 total={} inserted={} updated={}", records.size(), inserted, records.size() - inserted);
        return inserted;
    }

    private Object[] params(BookSourceRecord r) {
        boolean enabled = Boolean.TRUE.equals(r.getEnabled());
        return new Object[]{
                r.getBookSourceUrl(), r.getName(), r.getBookSourceGroup(), r.getBookSourceType(),
                enabled, enabled,
                r.getStatus(), r.getLastError(), r.getVersion() == null ? 0L : r.getVersion(),
                r.getSearchUrl(), r.getExploreUrl(), r.getRuleSearch(), r.getRuleBookInfo(),
                r.getRuleToc(), r.getRuleContent(), r.getHeader(), r.getLoginUrl(),
                r.getBookUrlPattern(), r.getConcurrentRate(), r.getRuleJson()
        };
    }

    @Override
    public void setEnabledForReader(Long id, boolean enabled) {
        // 单一开关：两列一起写，保持兼容镜像一致；version 恒定（不因开关递增）
        jdbcTemplate.update("UPDATE crawler_book_source SET enabled = ?, enabled_for_reader = ? WHERE id = ?",
                enabled, enabled, id);
        invalidate();
    }

    @Override
    public void updateStatus(Long id, String status, String lastError) {
        jdbcTemplate.update("UPDATE crawler_book_source SET status = ?, last_error = ? WHERE id = ?",
                status, lastError == null ? null : lastError.substring(0, Math.min(1024, lastError.length())), id);
        invalidate();
    }

    @Override
    public void invalidate() {
        byUrl.invalidateAll();
        byId.invalidateAll();
        // G14: 书源更新（version 变化）主动清正文缓存
        cacheStore.l1InvalidateAll();
    }

    public BookSourceDTO toDTO(BookSourceRecord r) {
        return BookSourceDTO.builder()
                .id(r.getId()).bookSourceUrl(r.getBookSourceUrl()).name(r.getName())
                .bookSourceGroup(r.getBookSourceGroup())
                .bookSourceType(r.getBookSourceType()).enabled(r.getEnabled())
                // 兼容镜像：对外只暴露一个开关，两列永远同值
                .enabledForReader(r.getEnabled()).status(r.getStatus())
                .lastError(r.getLastError()).version(r.getVersion()).updatedAt(r.getUpdatedAt())
                .build();
    }
}
