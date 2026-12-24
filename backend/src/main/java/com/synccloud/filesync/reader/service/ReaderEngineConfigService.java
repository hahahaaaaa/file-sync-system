package com.synccloud.filesync.reader.service;

import com.synccloud.filesync.reader.dto.ReaderEngineConfigDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/** G38: reader_engine_config 单行表（id=1 固定），不复用 reader_connection_config。 */
@Service
@RequiredArgsConstructor
public class ReaderEngineConfigService {

    private final JdbcTemplate jdbcTemplate;

    public ReaderEngineConfigDTO get() {
        List<ReaderEngineConfigDTO> rows = jdbcTemplate.query(
                "SELECT id, browser_profile_id, updated_at FROM reader_engine_config WHERE id = 1",
                (rs, i) -> ReaderEngineConfigDTO.builder()
                        .id(rs.getLong("id"))
                        .browserProfileId(rs.getString("browser_profile_id"))
                        .updatedAt(rs.getTimestamp("updated_at") == null
                                ? null : rs.getTimestamp("updated_at").toLocalDateTime().toString())
                        .build());
        return rows.isEmpty()
                ? ReaderEngineConfigDTO.builder().id(1L).browserProfileId(null).build()
                : rows.get(0);
    }

    public ReaderEngineConfigDTO save(String browserProfileId) {
        String normalized = (browserProfileId == null || browserProfileId.isBlank()) ? null : browserProfileId.trim();
        int updated = jdbcTemplate.update(
                "UPDATE reader_engine_config SET browser_profile_id = ?, updated_at = CURRENT_TIMESTAMP WHERE id = 1",
                normalized);
        if (updated == 0) {
            jdbcTemplate.update("INSERT INTO reader_engine_config (id, browser_profile_id, updated_at) "
                    + "VALUES (1, ?, CURRENT_TIMESTAMP)", normalized);
        }
        return get();
    }
}
