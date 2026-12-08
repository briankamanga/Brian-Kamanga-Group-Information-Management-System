package com.briankamangagroup.briankamangagroup_information_management_system.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;

class LocalFileParserServiceTest {
    private final LocalFileParserService parser = new LocalFileParserService();
    private final LocalWorkbookService workbookService = new LocalWorkbookService();

    @Test
    void parsesCsvHeadersAndQuotedValues() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "employees.csv",
                "text/csv",
                "Name,name,Notes\nAda,Byron,\"Research, analysis\"\n".getBytes(StandardCharsets.UTF_8));

        var parsed = parser.parse(file, null);

        assertEquals("employees.csv", parsed.fileName());
        assertEquals(List.of("Name", "name_2", "Notes"), parsed.tables().get(0).columns());
        assertEquals(List.of("Ada", "Byron", "Research, analysis"), parsed.tables().get(0).rows().get(0));
    }

    @Test
    void parsesEachWorkbookWorksheetAsATable() throws Exception {
        byte[] workbookBytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Staff");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("Name");
            header.createCell(1).setCellValue("Years");
            var row = sheet.createRow(1);
            row.createCell(0).setCellValue("Ada");
            row.createCell(1).setCellValue(8);
            workbook.createSheet("Departments");
            workbook.write(output);
            workbookBytes = output.toByteArray();
        }
        MockMultipartFile file = new MockMultipartFile(
                "file", "organization.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                workbookBytes);

        var parsed = parser.parse(file, null);

        assertEquals(List.of("Staff"), parsed.tables().stream().map(table -> table.name()).toList());
        assertEquals(List.of("Ada", "8"), parsed.tables().get(0).rows().get(0));
        assertEquals(List.of("Name", "Years"), parsed.tables().get(0).columns());
    }

    @Test
    void requiresAnExplicitDelimiterForTextFiles() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "notes.txt", "text/plain", "Name|Role\nAda|Engineer\n".getBytes(StandardCharsets.UTF_8));

        assertThrows(ResponseStatusException.class, () -> parser.parse(file, null));
        var parsed = parser.parse(file, "|");
        assertEquals(List.of("Name", "Role"), parsed.tables().get(0).columns());
        assertEquals(List.of("Ada", "Engineer"), parsed.tables().get(0).rows().get(0));
    }

    @Test
    void createsUpdatedWorkbookCopyWithEditedAndAddedRows() throws Exception {
        byte[] source;
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("Staff");
            var header = sheet.createRow(0);
            header.createCell(0).setCellValue("Name");
            header.createCell(1).setCellValue("Role");
            sheet.createRow(1).createCell(0).setCellValue("Ada");
            sheet.getRow(1).createCell(1).setCellValue("Engineer");
            sheet.createRow(2).createCell(0).setCellValue("Grace");
            sheet.getRow(2).createCell(1).setCellValue("Admiral");
            workbook.createSheet("Unchanged");
            workbook.write(output);
            source = output.toByteArray();
        }
        MockMultipartFile file = new MockMultipartFile(
                "file", "staff.xlsx", "application/octet-stream", source);

        var download = workbookService.update(file, List.of(
                new com.briankamangagroup.briankamangagroup_information_management_system.dto.ImportedFileTableDto(
                        "Staff",
                        List.of("Name", "Role", "is_active"),
                        List.of(
                                List.of("Ada Lovelace", "Engineer", "false"),
                                List.of("Katherine", "Admiral", "true")))));

        assertEquals("staff-updated.xlsx", download.fileName());
        try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(download.content()))) {
            var sheet = workbook.getSheet("Staff");
            assertEquals("Ada Lovelace", sheet.getRow(1).getCell(0).getStringCellValue());
            assertEquals("Katherine", sheet.getRow(2).getCell(0).getStringCellValue());
            assertEquals("is_active", sheet.getRow(0).getCell(2).getStringCellValue());
            assertEquals(false, sheet.getRow(1).getCell(2).getBooleanCellValue());
            assertEquals(true, sheet.getRow(2).getCell(2).getBooleanCellValue());
            assertEquals(2, sheet.getLastRowNum());
            assertEquals("Unchanged", workbook.getSheetName(1));
        }
    }
}
