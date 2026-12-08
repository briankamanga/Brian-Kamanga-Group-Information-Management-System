package com.briankamangagroup.briankamangagroup_information_management_system.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import com.briankamangagroup.briankamangagroup_information_management_system.dto.ImportedFileTableDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.ParsedFileDto;

@Service
public class LocalFileParserService {
    private static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    private static final int MAX_ROWS = 25_000;
    private static final int MAX_COLUMNS = 512;
    private static final Set<String> SPREADSHEET_EXTENSIONS = Set.of(".xlsx", ".xls");

    public ParsedFileDto parse(MultipartFile file, String requestedDelimiter) {
        if (file == null || file.isEmpty()) {
            throw badRequest("Choose a non-empty file to open");
        }
        if (file.getSize() > MAX_FILE_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Files must be 10 MB or smaller");
        }
        String fileName = safeFileName(file.getOriginalFilename());
        String extension = extension(fileName);
        try {
            List<ImportedFileTableDto> tables = SPREADSHEET_EXTENSIONS.contains(extension)
                    ? parseWorkbook(file)
                    : parseDelimitedFile(file, extension, requestedDelimiter);
            if (tables.isEmpty()) {
                throw badRequest("The selected file contains no worksheets or records");
            }
            return new ParsedFileDto(fileName, tables);
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Could not read the selected file", exception);
        } catch (RuntimeException exception) {
            if (exception instanceof ResponseStatusException responseStatusException) {
                throw responseStatusException;
            }
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Could not parse this file. Check its format, header row, and delimiter.",
                    exception);
        }
    }

    private List<ImportedFileTableDto> parseWorkbook(MultipartFile file) throws IOException {
        List<ImportedFileTableDto> tables = new ArrayList<>();
        int totalRows = 0;
        try (InputStream input = file.getInputStream(); Workbook workbook = WorkbookFactory.create(input)) {
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            for (int sheetIndex = 0; sheetIndex < workbook.getNumberOfSheets(); sheetIndex++) {
                var sheet = workbook.getSheetAt(sheetIndex);
                Row header = sheet.getRow(0);
                if (header == null || header.getLastCellNum() <= 0) continue;
                int columnCount = Math.min(header.getLastCellNum(), MAX_COLUMNS + 1);
                if (columnCount > MAX_COLUMNS) {
                    throw badRequest("Worksheets can contain at most 512 columns");
                }
                List<String> columns = uniqueHeaders(columnCount, index -> formatCell(header.getCell(index), formatter, evaluator));
                List<List<String>> rows = new ArrayList<>();
                for (int rowIndex = 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                    Row row = sheet.getRow(rowIndex);
                    if (row != null && row.getLastCellNum() > columnCount) {
                        throw badRequest("A worksheet data row contains more cells than the header row");
                    }
                    List<String> values = new ArrayList<>(columnCount);
                    boolean hasValue = false;
                    for (int columnIndex = 0; columnIndex < columnCount; columnIndex++) {
                        String value = row == null
                                ? ""
                                : formatCell(row.getCell(columnIndex), formatter, evaluator);
                        values.add(value);
                        hasValue |= !value.isEmpty();
                    }
                    if (hasValue) {
                        rows.add(values);
                        if (++totalRows > MAX_ROWS) {
                            throw new ResponseStatusException(
                                    HttpStatus.PAYLOAD_TOO_LARGE,
                                    "Files can contain at most 25,000 non-empty data rows");
                        }
                    }
                }
                tables.add(new ImportedFileTableDto(sheet.getSheetName(), columns, rows));
            }
        }
        return tables;
    }

    private List<ImportedFileTableDto> parseDelimitedFile(
            MultipartFile file,
            String extension,
            String requestedDelimiter) throws IOException {
        if (!Set.of(".csv", ".txt", ".tsv").contains(extension)) {
            throw badRequest("Supported formats are .xlsx, .xls, .csv, .txt, and .tsv");
        }
        char delimiter = resolveDelimiter(extension, requestedDelimiter);
        String content = new String(file.getBytes(), StandardCharsets.UTF_8);
        CSVFormat format = CSVFormat.DEFAULT.builder().setDelimiter(delimiter).get();
        try (CSVParser parser = CSVParser.parse(content, format)) {
            List<CSVRecord> records = parser.getRecords();
            if (records.isEmpty()) {
                throw badRequest("The selected file is empty");
            }
            CSVRecord header = records.get(0);
            if (header.size() == 0 || header.size() > MAX_COLUMNS) {
                throw badRequest("Files must have between 1 and 512 columns");
            }
            List<String> columns = uniqueHeaders(header.size(), header::get);
            List<List<String>> rows = new ArrayList<>();
            for (int recordIndex = 1; recordIndex < records.size(); recordIndex++) {
                CSVRecord record = records.get(recordIndex);
                if (record.size() > columns.size()) {
                    throw badRequest("A data row contains more fields than the header row");
                }
                List<String> values = new ArrayList<>(columns.size());
                boolean hasValue = false;
                for (int columnIndex = 0; columnIndex < columns.size(); columnIndex++) {
                    String value = columnIndex < record.size() ? record.get(columnIndex) : "";
                    values.add(value);
                    hasValue |= !value.isEmpty();
                }
                if (hasValue) {
                    rows.add(values);
                    if (rows.size() > MAX_ROWS) {
                        throw new ResponseStatusException(
                                HttpStatus.PAYLOAD_TOO_LARGE,
                                "Files can contain at most 25,000 non-empty data rows");
                    }
                }
            }
            String tableName = fileNameWithoutExtension(safeFileName(file.getOriginalFilename()));
            return List.of(new ImportedFileTableDto(tableName, columns, rows));
        }
    }

    private List<String> uniqueHeaders(int count, HeaderValue headerValue) {
        List<String> columns = new ArrayList<>(count);
        Set<String> used = new HashSet<>();
        for (int index = 0; index < count; index++) {
            String value = headerValue.get(index).trim();
            if (value.isEmpty()) value = "Column" + (index + 1);
            if (value.length() > 128) value = value.substring(0, 128);
            String candidate = value;
            int suffix = 2;
            while (!used.add(candidate.toLowerCase(Locale.ROOT))) {
                String ending = "_" + suffix++;
                candidate = value.substring(0, Math.min(value.length(), 128 - ending.length())) + ending;
            }
            columns.add(candidate);
        }
        return columns;
    }

    private String formatCell(Cell cell, DataFormatter formatter, FormulaEvaluator evaluator) {
        return cell == null ? "" : formatter.formatCellValue(cell, evaluator);
    }

    private char resolveDelimiter(String extension, String requestedDelimiter) {
        if (".csv".equals(extension)) return ',';
        String delimiter = requestedDelimiter == null ? "" : requestedDelimiter;
        if ("\\t".equals(delimiter)) return '\t';
        if (delimiter.length() != 1 || delimiter.charAt(0) == '\n' || delimiter.charAt(0) == '\r' || delimiter.charAt(0) == '"') {
            throw badRequest("Specify exactly one delimiter character (use \\t for tab)");
        }
        return delimiter.charAt(0);
    }

    private String safeFileName(String fileName) {
        if (fileName == null || fileName.isBlank()) return "uploaded-file";
        String normalized = fileName.replace('\\', '/');
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }

    private String extension(String fileName) {
        int separator = fileName.lastIndexOf('.');
        return separator < 0 ? "" : fileName.substring(separator).toLowerCase(Locale.ROOT);
    }

    private String fileNameWithoutExtension(String fileName) {
        int separator = fileName.lastIndexOf('.');
        return separator <= 0 ? fileName : fileName.substring(0, separator);
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    @FunctionalInterface
    private interface HeaderValue {
        String get(int index);
    }
}
