package com.briankamangagroup.briankamangagroup_information_management_system.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

class DatabaseExplorerServiceTest {
    @Test
    void listsColumnsInDatabaseDefinitionOrder() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        ResultSet tables = mock(ResultSet.class);
        ResultSet primaryKeys = mock(ResultSet.class);
        ResultSet columns = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getCatalog()).thenReturn("sample");
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getTables(eq("sample"), isNull(), eq("%"), any(String[].class))).thenReturn(tables);
        when(tables.next()).thenReturn(true, false);
        when(tables.getString("TABLE_SCHEM")).thenReturn("dbo");
        when(tables.getString("TABLE_NAME")).thenReturn("Employee");
        when(metadata.getPrimaryKeys("sample", "dbo", "Employee")).thenReturn(primaryKeys);
        when(primaryKeys.next()).thenReturn(false);
        when(metadata.getColumns("sample", "dbo", "Employee", "%")).thenReturn(columns);
        when(columns.next()).thenReturn(true, true, false);
        when(columns.getInt("ORDINAL_POSITION")).thenReturn(2, 1);
        when(columns.getString("COLUMN_NAME")).thenReturn("Second", "First");
        when(columns.getString("TYPE_NAME")).thenReturn("varchar");
        when(columns.getString("IS_AUTOINCREMENT")).thenReturn("NO");
        when(columns.getString("IS_GENERATEDCOLUMN")).thenReturn("NO");
        when(columns.getString("COLUMN_DEF")).thenReturn(null);
        when(columns.getInt("DATA_TYPE")).thenReturn(java.sql.Types.VARCHAR);
        when(columns.getInt("NULLABLE")).thenReturn(DatabaseMetaData.columnNullable);

        DatabaseExplorerService service = new DatabaseExplorerService(dataSource, jdbcTemplate, "dbo.Employee");

        assertEquals(List.of("First", "Second"), service.listTables().get(0).columns().stream()
                .map(column -> column.name())
                .toList());
    }

    @Test
    void rejectsTableNamesOutsideTheConfiguredAllowlistBeforeExecutingSql() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        Connection connection = mock(Connection.class);
        DatabaseMetaData metadata = mock(DatabaseMetaData.class);
        ResultSet tables = mock(ResultSet.class);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getCatalog()).thenReturn("sample");
        when(connection.getMetaData()).thenReturn(metadata);
        when(metadata.getTables(eq("sample"), isNull(), eq("%"), any(String[].class))).thenReturn(tables);
        when(tables.next()).thenReturn(true, false);
        when(tables.getString("TABLE_SCHEM")).thenReturn("dbo");
        when(tables.getString("TABLE_NAME")).thenReturn("Employee");

        DatabaseExplorerService service = new DatabaseExplorerService(dataSource, jdbcTemplate, "dbo.Employee");
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.createRecord(
                        "dbo.Employee; DROP TABLE Employee",
                        Map.of("name", "sample"),
                        "test-user"));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        verifyNoInteractions(jdbcTemplate);
    }
}
