package com.briankamangagroup.briankamangagroup_information_management_system.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.briankamangagroup.briankamangagroup_information_management_system.dto.ImportedFileTableDto;

@Service
public class LocalWorkbookService {
    private static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    private static final int MAX_ROWS = 25_000;
    private static final int MAX_COLUMNS = 512;

    public WorkbookDownload update(MultipartFile file, List<ImportedFileTableDto> tables) {
        if (file == null || file.isEmpty() || file.getSize() > MAX_FILE_BYTES) {
            throw badRequest("Choose a non-empty Excel workbook of 10 MB or smaller");
        }
        String fileName = safeFileName(file.getOriginalFilename());
        String extension = extension(fileName);
        if (!Set.of(".xlsx", ".xls").contains(extension)) {
            throw badRequest("Only Excel workbooks can be downloaded with edited rows");
        }
        validateTables(tables);

        try (InputStream input = file.getInputStream();
             Workbook workbook = WorkbookFactory.create(input);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            for (ImportedFileTableDto table : tables) {
                var sheet = workbook.getSheet(table.name());
                if (sheet == null) {
                    throw badRequest("The workbook no longer contains worksheet: " + table.name());
                }
                Row header = sheet.getRow(0);
                if (header == null || header.getLastCellNum() > table.columns().size()) {
                    throw badRequest("Worksheet columns changed after the file was opened");
                }
                for (int columnIndex = 0; columnIndex < table.columns().size(); columnIndex++) {
                    var cell = header.getCell(columnIndex);
                    if (cell == null) cell = header.createCell(columnIndex);
                    cell.setCellValue(table.columns().get(columnIndex));
                }

                int lastExistingRow = sheet.getLastRowNum();
                for (int rowIndex = 0; rowIndex < Math.max(lastExistingRow, table.rows().size()); rowIndex++) {
                    int sheetRowIndex = rowIndex + 1;
                    Row row = sheet.getRow(sheetRowIndex);
                    if (rowIndex >= table.rows().size()) {
                        if (row != null) sheet.removeRow(row);
                        continue;
                    }
                    if (row == null) row = sheet.createRow(sheetRowIndex);
                    for (int columnIndex = 0; columnIndex < table.columns().size(); columnIndex++) {
                        var cell = row.getCell(columnIndex);
                        if (cell == null) cell = row.createCell(columnIndex);
                        String value = table.rows().get(rowIndex).get(columnIndex);
                        if ("is_active".equalsIgnoreCase(table.columns().get(columnIndex))) {
                            cell.setCellValue(!Set.of("false", "0", "no")
                                    .contains(value.trim().toLowerCase(Locale.ROOT)));
                        } else {
                            cell.setCellValue(value);
                        }
                    }
                }
            }
            workbook.write(output);
            return new WorkbookDownload(
                    updatedFileName(fileName),
                    ".xlsx".equals(extension)
                            ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                            : "application/vnd.ms-excel",
                    output.toByteArray());
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not update the Excel workbook", exception);
        } catch (RuntimeException exception) {
            if (exception instanceof ResponseStatusException responseStatusException) throw responseStatusException;
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not update the Excel workbook", exception);
        }
    }

    private void validateTables(List<ImportedFileTableDto> tables) {
        if (tables == null || tables.isEmpty() || tables.size() > 200) {
            throw badRequest("The workbook must contain between 1 and 200 editable worksheets");
        }
        Set<String> names = new HashSet<>();
        int totalRows = 0;
        for (ImportedFileTableDto table : tables) {
            if (table == null || table.name() == null || table.name().isBlank()
                    || !names.add(table.name().toLowerCase(Locale.ROOT))) {
                throw badRequest("Worksheet names must be present and unique");
            }
            if (table.columns() == null || table.columns().isEmpty() || table.columns().size() > MAX_COLUMNS
                    || table.rows() == null) {
                throw badRequest("Worksheets must contain valid columns and rows");
            }
            Set<String> columns = new HashSet<>();
            for (String column : table.columns()) {
                if (column == null || column.isBlank() || column.length() > 128
                        || !columns.add(column.toLowerCase(Locale.ROOT))) {
                    throw badRequest("Worksheet column names must be present, unique, and no longer than 128 characters");
                }
            }
            totalRows += table.rows().size();
            if (totalRows > MAX_ROWS) {
                throw new ResponseStatusException(
                        HttpStatus.PAYLOAD_TOO_LARGE,
                        "Workbooks can contain at most 25,000 edited data rows");
            }
            for (List<String> row : table.rows()) {
                if (row == null || row.size() != table.columns().size() || row.stream().anyMatch(value -> value == null)) {
                    throw badRequest("Every edited row must contain a value for each worksheet column");
                }
            }
        }
    }

    private String safeFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) return "workbook.xlsx";
        String normalized = fileName.replace('\\', '/');
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }

    private String extension(String fileName) {
        int separator = fileName.lastIndexOf('.');
        return separator < 0 ? "" : fileName.substring(separator).toLowerCase(Locale.ROOT);
    }

    private String updatedFileName(String fileName) {
        int separator = fileName.lastIndexOf('.');
        String base = separator <= 0 ? fileName : fileName.substring(0, separator);
        String extension = separator <= 0 ? ".xlsx" : fileName.substring(separator);
        return base + "-updated" + extension;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public record WorkbookDownload(String fileName, String contentType, byte[] content) {
    }
}
