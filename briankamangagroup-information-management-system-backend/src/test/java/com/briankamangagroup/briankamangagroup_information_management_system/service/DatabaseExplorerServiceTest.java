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
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

class DatabaseExplorerServiceTest {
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
                () -> service.createRecord("dbo.Employee; DROP TABLE Employee", Map.of("name", "sample")));

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        verifyNoInteractions(jdbcTemplate);
    }
}
