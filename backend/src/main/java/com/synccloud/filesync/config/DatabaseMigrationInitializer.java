package com.synccloud.filesync.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.sql.ResultSet;
import java.sql.PreparedStatement;

@Slf4j
@Component
@RequiredArgsConstructor
public class DatabaseMigrationInitializer {

    private final DataSource dataSource;
    private final DatabaseProperties databaseProperties;

    @PostConstruct
    public void migrate() {
        String databaseType = databaseProperties.getType() == null ? "" : databaseProperties.getType().toLowerCase();
        if ("postgres".equals(databaseType) || "postgresql".equals(databaseType)) {
            try (Connection conn = dataSource.getConnection()) {
                ensurePostgresSchema(conn);
            } catch (Exception e) {
                log.warn("PostgreSQL schema migration failed: {}", e.getMessage());
            }
            return;
        }
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            try { st.execute("ALTER TABLE sync_history ALTER COLUMN operation_type VARCHAR(32)"); } catch (Exception ignored) {}
            try { st.execute("ALTER TABLE sync_history ALTER COLUMN status VARCHAR(32)"); } catch (Exception ignored) {}
            try { st.execute("ALTER TABLE sync_history ALTER COLUMN error_message VARCHAR(2048)"); } catch (Exception ignored) {}
            try {
                ResultSet rs = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'SYNC_HISTORY' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs.next()) {
                    String name = rs.getString(1);
                    try { 
                        // 尝试不加引号
                        st.execute("ALTER TABLE PUBLIC.SYNC_HISTORY DROP CONSTRAINT " + name);
                        log.info("Dropped CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            // 尝试使用引号
                            st.execute("ALTER TABLE PUBLIC.SYNC_HISTORY DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed (CONSTRAINTS): {}", e.getMessage());
            }
            try {
                ResultSet rs2 = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'SYNC_HISTORY' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs2.next()) {
                    String name = rs2.getString(1);
                    try {
                        st.execute("ALTER TABLE PUBLIC.SYNC_HISTORY DROP CONSTRAINT " + name);
                        log.info("Dropped CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            st.execute("ALTER TABLE PUBLIC.SYNC_HISTORY DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed (TABLE_CONSTRAINTS): {}", e.getMessage());
            }
            log.info("Database migration for sync_history completed");

            try { st.execute("ALTER TABLE emby_history ALTER COLUMN status VARCHAR(32)"); } catch (Exception ignored) {}
            try {
                ResultSet rs = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'EMBY_HISTORY' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs.next()) {
                    String name = rs.getString(1);
                    try {
                        st.execute("ALTER TABLE PUBLIC.EMBY_HISTORY DROP CONSTRAINT " + name);
                        log.info("Dropped EMBY_HISTORY CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            st.execute("ALTER TABLE PUBLIC.EMBY_HISTORY DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped EMBY_HISTORY CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop EMBY_HISTORY constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed for EMBY_HISTORY (CONSTRAINTS): {}", e.getMessage());
            }
            try {
                ResultSet rs2 = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'EMBY_HISTORY' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs2.next()) {
                    String name = rs2.getString(1);
                    try {
                        st.execute("ALTER TABLE PUBLIC.EMBY_HISTORY DROP CONSTRAINT " + name);
                        log.info("Dropped EMBY_HISTORY CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            st.execute("ALTER TABLE PUBLIC.EMBY_HISTORY DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped EMBY_HISTORY CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop EMBY_HISTORY constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed for EMBY_HISTORY (TABLE_CONSTRAINTS): {}", e.getMessage());
            }
            log.info("Database migration for emby_history completed");

            try {
                ensureVideoStrmSchema(conn);
            } catch (Exception e) {
                log.warn("Database migration for video_strm_* failed: {}", e.getMessage());
            }
            try { st.execute("ALTER TABLE duplicate_task ALTER COLUMN status VARCHAR(32)"); } catch (Exception ignored) {}
            try {
                ResultSet rs = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'DUPLICATE_TASK' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs.next()) {
                    String name = rs.getString(1);
                    try {
                        st.execute("ALTER TABLE PUBLIC.DUPLICATE_TASK DROP CONSTRAINT " + name);
                        log.info("Dropped DUPLICATE_TASK CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            st.execute("ALTER TABLE PUBLIC.DUPLICATE_TASK DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped DUPLICATE_TASK CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop DUPLICATE_TASK constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed for DUPLICATE_TASK (CONSTRAINTS): {}", e.getMessage());
            }
            try {
                ResultSet rs2 = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'DUPLICATE_TASK' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs2.next()) {
                    String name = rs2.getString(1);
                    try {
                        st.execute("ALTER TABLE PUBLIC.DUPLICATE_TASK DROP CONSTRAINT " + name);
                        log.info("Dropped DUPLICATE_TASK CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            st.execute("ALTER TABLE PUBLIC.DUPLICATE_TASK DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped DUPLICATE_TASK CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop DUPLICATE_TASK constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed for DUPLICATE_TASK (TABLE_CONSTRAINTS): {}", e.getMessage());
            }
            log.info("Database migration for duplicate_task completed");

            try { st.execute("ALTER TABLE duplicate_history ALTER COLUMN operation_type VARCHAR(32)"); } catch (Exception ignored) {}
            try { st.execute("ALTER TABLE duplicate_history ALTER COLUMN status VARCHAR(32)"); } catch (Exception ignored) {}
            try {
                ResultSet rs = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'DUPLICATE_HISTORY' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs.next()) {
                    String name = rs.getString(1);
                    try {
                        st.execute("ALTER TABLE PUBLIC.DUPLICATE_HISTORY DROP CONSTRAINT " + name);
                        log.info("Dropped DUPLICATE_HISTORY CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            st.execute("ALTER TABLE PUBLIC.DUPLICATE_HISTORY DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped DUPLICATE_HISTORY CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop DUPLICATE_HISTORY constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed for DUPLICATE_HISTORY (CONSTRAINTS): {}", e.getMessage());
            }
            try {
                ResultSet rs2 = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'DUPLICATE_HISTORY' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs2.next()) {
                    String name = rs2.getString(1);
                    try {
                        st.execute("ALTER TABLE PUBLIC.DUPLICATE_HISTORY DROP CONSTRAINT " + name);
                        log.info("Dropped DUPLICATE_HISTORY CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            st.execute("ALTER TABLE PUBLIC.DUPLICATE_HISTORY DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped DUPLICATE_HISTORY CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop DUPLICATE_HISTORY constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed for DUPLICATE_HISTORY (TABLE_CONSTRAINTS): {}", e.getMessage());
            }
            log.info("Database migration for duplicate_history completed");

            try { st.execute("ALTER TABLE duplicate_group ALTER COLUMN duplicate_type VARCHAR(32)"); } catch (Exception ignored) {}
            try { st.execute("ALTER TABLE duplicate_group MODIFY COLUMN duplicate_type VARCHAR(32)"); } catch (Exception ignored) {}
            try { st.execute("ALTER TABLE duplicate_group ALTER COLUMN status VARCHAR(32)"); } catch (Exception ignored) {}
            try { st.execute("ALTER TABLE duplicate_group MODIFY COLUMN status VARCHAR(32)"); } catch (Exception ignored) {}
            try {
                ResultSet rs = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'DUPLICATE_GROUP' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs.next()) {
                    String name = rs.getString(1);
                    try {
                        st.execute("ALTER TABLE PUBLIC.DUPLICATE_GROUP DROP CONSTRAINT " + name);
                        log.info("Dropped DUPLICATE_GROUP CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            st.execute("ALTER TABLE PUBLIC.DUPLICATE_GROUP DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped DUPLICATE_GROUP CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop DUPLICATE_GROUP constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed for DUPLICATE_GROUP (CONSTRAINTS): {}", e.getMessage());
            }
            try {
                ResultSet rs2 = conn.createStatement().executeQuery(
                        "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'DUPLICATE_GROUP' AND CONSTRAINT_TYPE = 'CHECK'");
                while (rs2.next()) {
                    String name = rs2.getString(1);
                    try {
                        st.execute("ALTER TABLE PUBLIC.DUPLICATE_GROUP DROP CONSTRAINT " + name);
                        log.info("Dropped DUPLICATE_GROUP CHECK constraint: {}", name);
                    } catch (Exception e1) {
                        try {
                            st.execute("ALTER TABLE PUBLIC.DUPLICATE_GROUP DROP CONSTRAINT \"" + name + "\"");
                            log.info("Dropped DUPLICATE_GROUP CHECK constraint (quoted): {}", name);
                        } catch (Exception e2) {
                            log.warn("Failed to drop DUPLICATE_GROUP constraint {}: {}", name, e2.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Listing constraints failed for DUPLICATE_GROUP (TABLE_CONSTRAINTS): {}", e.getMessage());
            }
            log.info("Database migration for duplicate_group completed");
            try {
                ensureCrawlerSchema(conn);
            } catch (Exception e) {
                log.warn("Database migration for crawler failed: {}", e.getMessage());
            }
        } catch (Exception e) {
            log.warn("Database migration failed: {}", e.getMessage());
        }
    }

    private void ensureCrawlerSchema(Connection conn) throws Exception {
        addColumnIfMissing(conn, "CRAWLER_TASK", "SESSION_PROFILE_ID", "VARCHAR(128)");
        addColumnIfMissing(conn, "CRAWLER_TASK", "PROXY_MODE", "VARCHAR(24)");
        addColumnIfMissing(conn, "CRAWLER_TASK", "PROXY_ID", "BIGINT");
        addColumnIfMissing(conn, "CRAWLER_TASK", "PROXY_NAME", "VARCHAR(80)");
        addColumnIfMissing(conn, "CRAWLER_TASK", "PROXY_SUMMARY", "VARCHAR(255)");
        addColumnIfMissing(conn, "CRAWLER_TASK", "BROWSER_INSTANCE_NAME", "VARCHAR(160)");
        addColumnIfMissing(conn, "CRAWLER_TASK", "BROWSER_INSTANCE_STATUS", "VARCHAR(24)");
        trySetDefaultAndBackfill(conn, "CRAWLER_TASK", "PROXY_MODE", "'SITE_DEFAULT'");
        trySetDefaultAndBackfill(conn, "CRAWLER_TASK", "BROWSER_INSTANCE_STATUS", "'CREATED'");
        if (!tableExists(conn, "CRAWLER_BROWSER_INSTANCE")) {
            tryExecute(conn, """
                    CREATE TABLE CRAWLER_BROWSER_INSTANCE (
                        ID BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                        TASK_ID BIGINT NOT NULL,
                        SITE_CODE VARCHAR(32) NOT NULL,
                        SESSION_PROFILE_ID VARCHAR(128),
                        MANAGER_PROFILE_ID VARCHAR(128),
                        MANAGER_PROFILE_NAME VARCHAR(160) NOT NULL,
                        PROXY_ID BIGINT,
                        STATUS VARCHAR(24) NOT NULL,
                        LAST_CDP_URL CLOB,
                        LAST_ERROR CLOB,
                        CREATED_AT TIMESTAMP,
                        UPDATED_AT TIMESTAMP
                    )
                    """);
            tryExecute(conn, "CREATE UNIQUE INDEX IDX_CRAWLER_BROWSER_INSTANCE_TASK ON CRAWLER_BROWSER_INSTANCE(TASK_ID)");
            tryExecute(conn, "CREATE INDEX IDX_CRAWLER_BROWSER_INSTANCE_STATUS ON CRAWLER_BROWSER_INSTANCE(STATUS)");
        }
    }

    private void ensurePostgresSchema(Connection conn) {
        normalizePostgresTextColumn(conn, "file_filter_list", "file_id", "VARCHAR(255)");
        normalizePostgresTextColumn(conn, "file_filter_list", "pick_code", "VARCHAR(255)");
        normalizePostgresTextColumn(conn, "file_filter_list", "file_name", "VARCHAR(1024)");
        normalizePostgresTextColumn(conn, "file_filter_list", "file_path", "TEXT");
        normalizePostgresTextColumn(conn, "file_filter_list", "base_code", "VARCHAR(255)");
        normalizePostgresTextColumn(conn, "file_filter_list", "list_type", "VARCHAR(32)");
        normalizePostgresTextColumn(conn, "file_filter_list", "reason", "TEXT");
        try {
            addPostgresColumnIfMissing(conn, "sync_task", "execution_mode", "VARCHAR(32) DEFAULT 'SERVER'");
            normalizePostgresTextColumn(conn, "sync_task", "execution_mode", "VARCHAR(32)");
            setPostgresDefaultAndBackfill(conn, "sync_task", "execution_mode", "'SERVER'");
            addPostgresColumnIfMissing(conn, "sync_task", "hash_compare_enabled", "BOOLEAN DEFAULT FALSE");
            tryExecute(conn, "UPDATE sync_task SET hash_compare_enabled = FALSE WHERE hash_compare_enabled IS NULL");
            addPostgresColumnIfMissing(conn, "sync_template", "hash_compare_enabled", "BOOLEAN DEFAULT FALSE");
            tryExecute(conn, "UPDATE sync_template SET hash_compare_enabled = FALSE WHERE hash_compare_enabled IS NULL");
        } catch (Exception e) {
            log.warn("PostgreSQL sync task hash compare migration failed: {}", e.getMessage());
        }
        try {
            addPostgresColumnIfMissing(conn, "duplicate_task", "execution_mode", "VARCHAR(32) DEFAULT 'SERVER'");
            normalizePostgresTextColumn(conn, "duplicate_task", "execution_mode", "VARCHAR(32)");
            setPostgresDefaultAndBackfill(conn, "duplicate_task", "execution_mode", "'SERVER'");
        } catch (Exception e) {
            log.warn("PostgreSQL duplicate task execution mode migration failed: {}", e.getMessage());
        }
        try {
            ensurePostgresCrawlerSchema(conn);
        } catch (Exception e) {
            log.warn("PostgreSQL crawler schema migration failed: {}", e.getMessage());
        }
    }

    private void ensurePostgresCrawlerSchema(Connection conn) throws Exception {
        addPostgresColumnIfMissing(conn, "crawler_task", "session_profile_id", "VARCHAR(128)");
        addPostgresColumnIfMissing(conn, "crawler_task", "proxy_mode", "VARCHAR(24)");
        addPostgresColumnIfMissing(conn, "crawler_task", "proxy_id", "BIGINT");
        addPostgresColumnIfMissing(conn, "crawler_task", "proxy_name", "VARCHAR(80)");
        addPostgresColumnIfMissing(conn, "crawler_task", "proxy_summary", "VARCHAR(255)");
        addPostgresColumnIfMissing(conn, "crawler_task", "browser_instance_name", "VARCHAR(160)");
        addPostgresColumnIfMissing(conn, "crawler_task", "browser_instance_status", "VARCHAR(24)");
        addPostgresColumnIfMissing(conn, "crawler_task", "queue_token", "VARCHAR(64)");
        tryExecute(conn, "UPDATE crawler_task SET proxy_mode = 'SITE_DEFAULT' WHERE proxy_mode IS NULL");
        tryExecute(conn, "UPDATE crawler_task SET session_profile_id = site_code || '-main' WHERE session_profile_id IS NULL");
        tryExecute(conn, "UPDATE crawler_task SET browser_instance_name = 'crawler-' || site_code || '-task-' || id WHERE browser_instance_name IS NULL");
        tryExecute(conn, "UPDATE crawler_task SET browser_instance_status = 'CREATED' WHERE browser_instance_status IS NULL");
        if (!postgresTableExists(conn, "crawler_browser_instance")) {
            tryExecute(conn, """
                    CREATE TABLE crawler_browser_instance (
                        id BIGSERIAL PRIMARY KEY,
                        task_id BIGINT NOT NULL,
                        site_code VARCHAR(32) NOT NULL,
                        session_profile_id VARCHAR(128),
                        manager_profile_id VARCHAR(128),
                        manager_profile_name VARCHAR(160) NOT NULL,
                        proxy_id BIGINT,
                        status VARCHAR(24) NOT NULL DEFAULT 'CREATED',
                        last_cdp_url TEXT,
                        last_error TEXT,
                        created_at TIMESTAMP,
                        updated_at TIMESTAMP
                    )
                    """);
            tryExecute(conn, "CREATE UNIQUE INDEX idx_crawler_browser_instance_task ON crawler_browser_instance(task_id)");
            tryExecute(conn, "CREATE INDEX idx_crawler_browser_instance_status ON crawler_browser_instance(status)");
        }
    }

    private void normalizePostgresTextColumn(Connection conn, String tableName, String columnName, String targetType) {
        String dataType = getPostgresColumnDataType(conn, tableName, columnName);
        if (dataType == null) {
            return;
        }

        if ("bytea".equals(dataType)) {
            if (tryExecute(conn, "ALTER TABLE " + tableName + " ALTER COLUMN " + columnName
                    + " TYPE " + targetType + " USING convert_from(" + columnName + ", 'UTF8')")) {
                log.info("Converted PostgreSQL column {}.{} from bytea to {}", tableName, columnName, targetType);
                return;
            }
            if (tryExecute(conn, "ALTER TABLE " + tableName + " ALTER COLUMN " + columnName
                    + " TYPE " + targetType + " USING encode(" + columnName + ", 'escape')")) {
                log.info("Converted PostgreSQL column {}.{} from bytea to {} using escaped bytes", tableName, columnName, targetType);
            }
            return;
        }

        if ("text".equals(dataType) || dataType.startsWith("character")) {
            return;
        }

        if (tryExecute(conn, "ALTER TABLE " + tableName + " ALTER COLUMN " + columnName
                + " TYPE " + targetType + " USING " + columnName + "::text")) {
            log.info("Normalized PostgreSQL column {}.{} to {}", tableName, columnName, targetType);
        }
    }

    private String getPostgresColumnDataType(Connection conn, String tableName, String columnName) {
        String sql = """
                SELECT data_type
                FROM information_schema.columns
                WHERE table_schema = 'public' AND table_name = ? AND column_name = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tableName);
            ps.setString(2, columnName);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return rs.getString(1);
            }
        } catch (Exception e) {
            log.warn("Failed to inspect PostgreSQL column {}.{}: {}", tableName, columnName, e.getMessage());
            return null;
        }
    }

    private void addPostgresColumnIfMissing(Connection conn, String tableName, String columnName, String ddlType) throws Exception {
        if (!postgresTableExists(conn, tableName) || getPostgresColumnDataType(conn, tableName, columnName) != null) {
            return;
        }
        try (Statement st = conn.createStatement()) {
            st.execute("ALTER TABLE " + tableName + " ADD COLUMN " + columnName + " " + ddlType);
            log.info("Added PostgreSQL column {}.{} {}", tableName, columnName, ddlType);
        }
    }

    private void setPostgresDefaultAndBackfill(Connection conn, String tableName, String columnName, String defaultValue) {
        tryExecute(conn, "ALTER TABLE " + tableName + " ALTER COLUMN " + columnName + " SET DEFAULT " + defaultValue);
        tryExecute(conn, "UPDATE " + tableName + " SET " + columnName + " = " + defaultValue + " WHERE " + columnName + " IS NULL");
    }

    private boolean postgresTableExists(Connection conn, String tableName) throws Exception {
        String sql = """
                SELECT COUNT(1)
                FROM information_schema.tables
                WHERE table_schema = 'public' AND table_name = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }
    }

    private boolean tryExecute(Connection conn, String sql) {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
            return true;
        } catch (Exception e) {
            log.warn("SQL migration skipped: {}; reason: {}", sql, e.getMessage());
            return false;
        }
    }

    private void ensureVideoStrmSchema(Connection conn) throws Exception {
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "CLOUD_ACCOUNT_ID", "BIGINT");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "TASK_NAME", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "ROOT_CID", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "ROOT_PATH", "VARCHAR(1024)");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "OUTPUT_BASE_PATH", "VARCHAR(1024)");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "INCLUDE_SUB_DIRECTORIES", "BOOLEAN");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "CONCURRENCY", "INT");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "CRON_EXPRESSION", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "SCHEDULE_ENABLED", "BOOLEAN");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "DELETE_CLOUD_WHEN_STRM_MISSING", "BOOLEAN");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "DELETE_STRM_WHEN_CLOUD_MISSING", "BOOLEAN");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "REALTIME_WATCH_ENABLED", "BOOLEAN");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "URL_EXPIRY_DAYS", "INT");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "URL_EXPIRY_HOURS", "INT");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "PROBE_ENABLED", "BOOLEAN");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "PROBE_INTERVAL_MINUTES", "INT");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "PROBE_LAST_RUN_AT", "TIMESTAMP");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "EMBY_REFRESH_ENABLED", "BOOLEAN");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "EMBY_SERVER_URL", "VARCHAR(1024)");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "EMBY_API_KEY", "CLOB");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "EMBY_REFRESH_MODE", "VARCHAR(64)");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "EMBY_LIBRARY_IDS", "CLOB");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "CREATED_AT", "TIMESTAMP");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "UPDATED_AT", "TIMESTAMP");

        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "ROOT_CID", "'0'");
        trySetNullable(conn, "VIDEO_STRM_TASK", "ROOT_CID");

        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "DELETE_CLOUD_WHEN_STRM_MISSING", "FALSE");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "DELETE_STRM_WHEN_CLOUD_MISSING", "TRUE");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "SCHEDULE_ENABLED", "FALSE");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "REALTIME_WATCH_ENABLED", "TRUE");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "INCLUDE_SUB_DIRECTORIES", "TRUE");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "PROBE_ENABLED", "FALSE");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "PROBE_INTERVAL_MINUTES", "30");

        try (Statement st = conn.createStatement()) {
            st.execute("UPDATE VIDEO_STRM_TASK SET URL_EXPIRY_HOURS = URL_EXPIRY_DAYS * 24 WHERE URL_EXPIRY_HOURS IS NULL AND URL_EXPIRY_DAYS IS NOT NULL");
        } catch (Exception ignored) {
        }
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "URL_EXPIRY_HOURS", "240");
        
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "SYNC_MOVE_RENAME", "BOOLEAN");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "SYNC_MOVE_RENAME", "FALSE");

        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "GENERATE_MODE", "VARCHAR(32)");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "GENERATE_MODE", "'FULL'");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "REFRESH_MODE", "VARCHAR(32)");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "REFRESH_MODE", "'FAILED_ONLY'");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "REFRESH_CRON_EXPRESSION", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "PLAYBACK_FAILED_SECONDS", "INT");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "PLAYBACK_FAILED_SECONDS", "5");
        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "WEBHOOK_ENABLED", "BOOLEAN");
        trySetDefaultAndBackfill(conn, "VIDEO_STRM_TASK", "WEBHOOK_ENABLED", "FALSE");

        addColumnIfMissing(conn, "VIDEO_STRM_TASK", "REDIRECT_BASE_URL", "VARCHAR(255)");

        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "TASK_ID", "BIGINT");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "FILE_ID", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "PICK_CODE", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "SHA1", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "VIDEO_NAME", "VARCHAR(1024)");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "VIDEO_CID", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "VIDEO_RELATIVE_PATH", "CLOB");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "STRM_PATH", "CLOB");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "LAST_PLAY_URL_HASH", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "LAST_GENERATED_AT", "TIMESTAMP");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "STATUS", "VARCHAR(16)");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "LAST_ERROR", "CLOB");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "CREATED_AT", "TIMESTAMP");
        addColumnIfMissing(conn, "VIDEO_STRM_MAPPING", "UPDATED_AT", "TIMESTAMP");

        try {
            conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_MAPPING ALTER COLUMN PICK_CODE VARCHAR(255) NULL");
            log.info("Set PICK_CODE column to nullable");
        } catch (Exception ignored) {
        }

        try {
            ResultSet rs = conn.createStatement().executeQuery(
                    "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'VIDEO_STRM_MAPPING' AND CONSTRAINT_TYPE = 'CHECK'");
            while (rs.next()) {
                String name = rs.getString(1);
                log.info("Found VIDEO_STRM_MAPPING CHECK constraint: {}", name);
                try {
                    conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_MAPPING DROP CONSTRAINT " + name);
                    log.info("Dropped VIDEO_STRM_MAPPING CHECK constraint: {}", name);
                } catch (Exception e1) {
                    try {
                        conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_MAPPING DROP CONSTRAINT \"" + name + "\"");
                        log.info("Dropped VIDEO_STRM_MAPPING CHECK constraint (quoted): {}", name);
                    } catch (Exception e2) {
                        log.warn("Failed to drop VIDEO_STRM_MAPPING constraint {}: {}", name, e2.getMessage());
                    }
                }
            }
        } catch (Exception ignored) {
        }

        try {
            ResultSet rs = conn.createStatement().executeQuery(
                    "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'VIDEO_STRM_TASK' AND CONSTRAINT_TYPE = 'CHECK'");
            while (rs.next()) {
                String name = rs.getString(1);
                log.info("Found VIDEO_STRM_TASK CHECK constraint: {}", name);
                try {
                    conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_TASK DROP CONSTRAINT " + name);
                    log.info("Dropped VIDEO_STRM_TASK CHECK constraint: {}", name);
                } catch (Exception e1) {
                    try {
                        conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_TASK DROP CONSTRAINT \"" + name + "\"");
                        log.info("Dropped VIDEO_STRM_TASK CHECK constraint (quoted): {}", name);
                    } catch (Exception e2) {
                        log.warn("Failed to drop VIDEO_STRM_TASK constraint {}: {}", name, e2.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Failed to query VIDEO_STRM_TASK constraints: {}", e.getMessage());
        }

        try {
            ResultSet rs2 = conn.createStatement().executeQuery(
                    "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'VIDEO_STRM_TASK' AND CONSTRAINT_TYPE = 'CHECK'");
            while (rs2.next()) {
                String name = rs2.getString(1);
                log.info("Found VIDEO_STRM_TASK TABLE_CONSTRAINT: {}", name);
                try {
                    conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_TASK DROP CONSTRAINT " + name);
                    log.info("Dropped VIDEO_STRM_TASK TABLE_CONSTRAINT: {}", name);
                } catch (Exception e1) {
                    try {
                        conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_TASK DROP CONSTRAINT \"" + name + "\"");
                        log.info("Dropped VIDEO_STRM_TASK TABLE_CONSTRAINT (quoted): {}", name);
                    } catch (Exception e2) {
                        log.warn("Failed to drop VIDEO_STRM_TASK TABLE_CONSTRAINT {}: {}", name, e2.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Failed to query VIDEO_STRM_TASK TABLE_CONSTRAINTS: {}", e.getMessage());
        }

        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "TASK_ID", "BIGINT");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "OPERATION_TYPE", "VARCHAR(32)");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "STATUS", "VARCHAR(16)");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "FILE_NAME", "VARCHAR(1024)");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "LOCAL_PATH", "CLOB");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "CLOUD_PATH", "CLOB");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "FILE_SIZE", "BIGINT");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "ERROR_MESSAGE", "CLOB");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "OPERATION_TIME", "TIMESTAMP");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "DURATION_MS", "BIGINT");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "PROVIDER", "VARCHAR(64)");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "CLOUD_ACCOUNT_ID", "BIGINT");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "SHA1", "VARCHAR(255)");
        addColumnIfMissing(conn, "VIDEO_STRM_HISTORY", "OPERATOR", "VARCHAR(255)");

        try { conn.createStatement().execute("ALTER TABLE video_strm_history ALTER COLUMN operation_type VARCHAR(32)"); } catch (Exception ignored) {}
        try { conn.createStatement().execute("ALTER TABLE video_strm_history ALTER COLUMN status VARCHAR(32)"); } catch (Exception ignored) {}
        try {
            ResultSet rs = conn.createStatement().executeQuery(
                    "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'VIDEO_STRM_HISTORY' AND CONSTRAINT_TYPE = 'CHECK'");
            while (rs.next()) {
                String name = rs.getString(1);
                try {
                    conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_HISTORY DROP CONSTRAINT " + name);
                } catch (Exception e1) {
                    try {
                        conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_HISTORY DROP CONSTRAINT \"" + name + "\"");
                    } catch (Exception ignored) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
        try {
            ResultSet rs2 = conn.createStatement().executeQuery(
                    "SELECT CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = 'VIDEO_STRM_HISTORY' AND CONSTRAINT_TYPE = 'CHECK'");
            while (rs2.next()) {
                String name = rs2.getString(1);
                try {
                    conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_HISTORY DROP CONSTRAINT " + name);
                } catch (Exception e1) {
                    try {
                        conn.createStatement().execute("ALTER TABLE PUBLIC.VIDEO_STRM_HISTORY DROP CONSTRAINT \"" + name + "\"");
                    } catch (Exception ignored2) {
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void trySetDefaultAndBackfill(Connection conn, String tableName, String columnName, String defaultValue) {
        try (Statement st = conn.createStatement()) {
            st.execute("ALTER TABLE " + tableName + " ALTER COLUMN " + columnName + " SET DEFAULT " + defaultValue);
        } catch (Exception ignored) {
        }
        try (Statement st = conn.createStatement()) {
            st.execute("UPDATE " + tableName + " SET " + columnName + " = " + defaultValue + " WHERE " + columnName + " IS NULL");
        } catch (Exception ignored) {
        }
    }

    private void addColumnIfMissing(Connection conn, String tableName, String columnName, String ddlType) throws Exception {
        if (!tableExists(conn, tableName)) {
            return;
        }
        if (columnExists(conn, tableName, columnName)) {
            return;
        }
        try (Statement st = conn.createStatement()) {
            st.execute("ALTER TABLE " + tableName + " ADD COLUMN " + columnName + " " + ddlType);
            log.info("Added column {}.{} {}", tableName, columnName, ddlType);
        }
    }

    private boolean tableExists(Connection conn, String tableName) throws Exception {
        String sql = "SELECT COUNT(1) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tableName.toUpperCase());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return false;
                return rs.getInt(1) > 0;
            }
        }
    }
    private void trySetNullable(Connection conn, String tableName, String columnName) {
        try (Statement st = conn.createStatement()) {
            st.execute("ALTER TABLE " + tableName + " ALTER COLUMN " + columnName + " SET NULL");
        } catch (Exception ignored) {
        }
    }


    private boolean columnExists(Connection conn, String tableName, String columnName) throws Exception {
        String sql = "SELECT COUNT(1) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = ? AND COLUMN_NAME = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tableName.toUpperCase());
            ps.setString(2, columnName.toUpperCase());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return false;
                return rs.getInt(1) > 0;
            }
        }
    }
}
