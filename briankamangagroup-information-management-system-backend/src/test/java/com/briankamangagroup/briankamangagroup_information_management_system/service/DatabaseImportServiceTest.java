package com.briankamangagroup.briankamangagroup_information_management_system.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.Set;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.briankamangagroup.briankamangagroup_information_management_system.dto.SaveImportedTableRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppImportedTableRepository;

class DatabaseImportServiceTest {
    @Test
    void identifiesNewColumnsWithoutRemovingExistingColumns() {
        List<String> missing = DatabaseImportService.missingColumns(
                List.of("Name", "Department"),
                Set.of("name", "LegacyCode"));

        assertEquals(List.of("Department"), missing);
    }

    @Test
    void rejectsDuplicateColumnNamesBeforeConnectingToDatabase() {
        DataSource dataSource = mock(DataSource.class);
        AppImportedTableRepository importedTables = mock(AppImportedTableRepository.class);
        DatabaseImportService service = new DatabaseImportService(dataSource, importedTables);
        SaveImportedTableRequest request = new SaveImportedTableRequest(
                "sample",
                "dbo",
                "StaffImport",
                List.of("Name", "name"),
                List.of(List.of("Ada", "Engineer")));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.save(request, "test-user"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        verifyNoInteractions(dataSource, importedTables);
    }

    @Test
    void rejectsUnsafeTargetIdentifiersBeforeConnectingToDatabase() {
        DataSource dataSource = mock(DataSource.class);
        AppImportedTableRepository importedTables = mock(AppImportedTableRepository.class);
        DatabaseImportService service = new DatabaseImportService(dataSource, importedTables);
        SaveImportedTableRequest request = new SaveImportedTableRequest(
                "sample",
                "dbo",
                "Staff]; DROP TABLE Users;--",
                List.of("Name"),
                List.of(List.of("Ada")));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.save(request, "test-user"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        verifyNoInteractions(dataSource, importedTables);
    }

    @Test
    void rejectsMissingMatchKeysBeforeConnectingToDatabase() {
        DataSource dataSource = mock(DataSource.class);
        AppImportedTableRepository importedTables = mock(AppImportedTableRepository.class);
        DatabaseImportService service = new DatabaseImportService(dataSource, importedTables);
        SaveImportedTableRequest request = new SaveImportedTableRequest(
                "sample",
                "dbo",
                "StaffImport",
                List.of("Name"),
                List.of(List.of("Ada")));

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.save(request, "test-user"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        verifyNoInteractions(dataSource, importedTables);
    }

    @Test
    void rejectsDuplicateMatchKeysBeforeConnectingToDatabase() {
        DataSource dataSource = mock(DataSource.class);
        AppImportedTableRepository importedTables = mock(AppImportedTableRepository.class);
        DatabaseImportService service = new DatabaseImportService(dataSource, importedTables);
        SaveImportedTableRequest request = new SaveImportedTableRequest(
                "sample",
                "dbo",
                "StaffImport",
                List.of("Name"),
                List.of(List.of("Ada"), List.of("ada")),
                "staff.csv",
                null,
                List.of("Name"),
                null,
                false,
                null);

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.save(request, "test-user"));

        assertEquals(HttpStatus.BAD_REQUEST, exception.getStatusCode());
        verifyNoInteractions(dataSource, importedTables);
    }
}
