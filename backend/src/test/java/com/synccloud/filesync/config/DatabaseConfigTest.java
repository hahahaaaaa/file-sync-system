package com.synccloud.filesync.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DatabaseConfigTest {
    
    @Mock
    private DatabaseProperties databaseProperties;
    
    @InjectMocks
    private DatabaseConfig databaseConfig;
    
    @Test
    void shouldCreateH2DataSource() {
        // Arrange
        when(databaseProperties.getType()).thenReturn("h2");
        DatabaseProperties.H2Properties h2Props = new DatabaseProperties.H2Properties();
        h2Props.setFilePath("./test-data/filesync");
        when(databaseProperties.getH2()).thenReturn(h2Props);
        
        // Act
        DataSource dataSource = databaseConfig.dataSource();
        
        // Assert
        assertNotNull(dataSource);
    }
    
    @Test
    void shouldCreateSqliteDataSource() {
        // Arrange
        when(databaseProperties.getType()).thenReturn("sqlite");
        DatabaseProperties.SqliteProperties sqliteProps = new DatabaseProperties.SqliteProperties();
        sqliteProps.setFilePath("./test-data/filesync.db");
        when(databaseProperties.getSqlite()).thenReturn(sqliteProps);
        
        // Act
        DataSource dataSource = databaseConfig.dataSource();
        
        // Assert
        assertNotNull(dataSource);
    }
    
    @Test
    void shouldCreateMysqlDataSource() {
        // Arrange
        when(databaseProperties.getType()).thenReturn("mysql");
        DatabaseProperties.MysqlProperties mysqlProps = new DatabaseProperties.MysqlProperties();
        mysqlProps.setHost("localhost");
        mysqlProps.setPort(3306);
        mysqlProps.setDatabase("testdb");
        mysqlProps.setUsername("root");
        mysqlProps.setPassword("password");
        mysqlProps.setUseSsl(false);
        when(databaseProperties.getMysql()).thenReturn(mysqlProps);
        
        // Act
        DataSource dataSource = databaseConfig.dataSource();
        
        // Assert
        assertNotNull(dataSource);
    }
    
    @Test
    void shouldThrowExceptionForUnsupportedType() {
        // Arrange
        when(databaseProperties.getType()).thenReturn("oracle");
        
        // Act & Assert
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () -> databaseConfig.dataSource());
        assertTrue(exception.getMessage().contains("Unsupported database type"));
        assertTrue(exception.getMessage().contains("oracle"));
    }
    
    @Test
    void shouldHandleCaseInsensitiveType() {
        // Arrange
        when(databaseProperties.getType()).thenReturn("H2");
        DatabaseProperties.H2Properties h2Props = new DatabaseProperties.H2Properties();
        when(databaseProperties.getH2()).thenReturn(h2Props);
        
        // Act
        DataSource dataSource = databaseConfig.dataSource();
        
        // Assert
        assertNotNull(dataSource);
    }
}
