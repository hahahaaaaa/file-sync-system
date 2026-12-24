package com.synccloud.filesync.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DatabaseConfigTest {

    @Mock
    private DatabaseProperties databaseProperties;

    @InjectMocks
    private DatabaseConfig databaseConfig;

    @Test
    void shouldCreatePostgresDataSource() {
        when(databaseProperties.getType()).thenReturn("postgres");
        DatabaseProperties.PostgresProperties postgres = new DatabaseProperties.PostgresProperties();
        postgres.setHost("localhost");
        postgres.setPort(5432);
        postgres.setDatabase("testdb");
        postgres.setUsername("filesync");
        postgres.setPassword("password");
        when(databaseProperties.getPostgres()).thenReturn(postgres);

        DataSource dataSource = databaseConfig.dataSource();

        assertNotNull(dataSource);
    }

    @Test
    void shouldThrowExceptionForUnsupportedType() {
        when(databaseProperties.getType()).thenReturn("oracle");

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> databaseConfig.dataSource());
        assertTrue(exception.getMessage().contains("Unsupported database type"));
        assertTrue(exception.getMessage().contains("oracle"));
    }

    @Test
    void shouldHandlePostgresqlAliasAndCaseInsensitiveType() {
        when(databaseProperties.getType()).thenReturn("POSTGRESQL");
        DatabaseProperties.PostgresProperties postgres = new DatabaseProperties.PostgresProperties();
        when(databaseProperties.getPostgres()).thenReturn(postgres);

        DataSource dataSource = databaseConfig.dataSource();

        assertNotNull(dataSource);
    }
}
