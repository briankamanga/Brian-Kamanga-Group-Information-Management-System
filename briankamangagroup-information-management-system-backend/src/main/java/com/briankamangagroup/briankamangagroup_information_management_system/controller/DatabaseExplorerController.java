package com.briankamangagroup.briankamangagroup_information_management_system.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.briankamangagroup.briankamangagroup_information_management_system.dto.DatabaseImportTargetDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.DatabasePageDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.DatabaseTableDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.ImportedTablePreviewDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.ParsedFileDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.RecordActivationRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.RecordMutationRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.SaveImportedTableRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.SavedImportedTableDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.UpdateWorkbookRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.service.DatabaseImportService;
import com.briankamangagroup.briankamangagroup_information_management_system.service.DatabaseExplorerService;
import com.briankamangagroup.briankamangagroup_information_management_system.service.LocalFileParserService;
import com.briankamangagroup.briankamangagroup_information_management_system.service.LocalWorkbookService;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/database")
@RequiredArgsConstructor
public class DatabaseExplorerController {
    private final DatabaseExplorerService databaseExplorerService;
    private final LocalFileParserService localFileParserService;
    private final LocalWorkbookService localWorkbookService;
    private final DatabaseImportService databaseImportService;

    @PostMapping("/local-file/parse")
    @PreAuthorize("hasAuthority('database:read')")
    public ParsedFileDto parseLocalFile(
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) String delimiter) {
        return localFileParserService.parse(file, delimiter);
    }

    @GetMapping("/local-file/targets")
    @PreAuthorize("hasAuthority('database:read')")
    public DatabaseImportTargetDto localFileImportTargets() {
        return databaseImportService.targets();
    }

    @PostMapping("/local-file/preview")
    @PreAuthorize("hasAuthority('database:read')")
    public ImportedTablePreviewDto previewLocalFileTable(
            @RequestBody SaveImportedTableRequest request) {
        return databaseImportService.preview(request);
    }

    @PostMapping(value = "/local-file/workbook", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('database:read')")
    public ResponseEntity<byte[]> downloadEditedWorkbook(
            @RequestPart("file") MultipartFile file,
            @RequestPart("tables") UpdateWorkbookRequest request) {
        LocalWorkbookService.WorkbookDownload download =
                localWorkbookService.update(file, request.tables());
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        org.springframework.http.ContentDisposition.attachment()
                                .filename(download.fileName())
                                .build()
                                .toString())
                .body(download.content());
    }

    @PostMapping("/local-file/save")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('database:create') and hasAuthority('database:update') and (!#p0.deleteMissing() or hasAuthority('database:delete'))")
    public SavedImportedTableDto saveLocalFileTable(
            @RequestBody SaveImportedTableRequest request,
            Authentication authentication) {
        return databaseImportService.save(request, authentication.getName());
    }

    @GetMapping("/health")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('database:read')")
    public void checkDatabaseConnection() {
        databaseExplorerService.checkConnection();
    }

    @GetMapping("/tables")
    public List<DatabaseTableDto> listTables() {
        return databaseExplorerService.listTables();
    }

    @GetMapping("/records")
    public DatabasePageDto listRecords(
            @RequestParam String table,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        return databaseExplorerService.listRecords(table, page, size);
    }

    @PostMapping("/records")
    @ResponseStatus(HttpStatus.CREATED)
    public void createRecord(
            @RequestParam String table,
            @RequestBody Map<String, Object> values,
            Authentication authentication) {
        databaseExplorerService.createRecord(table, values, authentication.getName());
    }

    @PutMapping("/records")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateRecord(
            @RequestParam String table,
            @RequestBody RecordMutationRequest request,
            Authentication authentication) {
        databaseExplorerService.updateRecord(table, request.key(), request.values(), authentication.getName());
    }

    @DeleteMapping("/records")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRecord(
            @RequestParam String table,
            @RequestBody RecordMutationRequest request) {
        databaseExplorerService.deleteRecord(table, request.key());
    }

    @PatchMapping("/records/activation")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void setRecordActive(
            @RequestParam String table,
            @RequestBody RecordActivationRequest request,
            Authentication authentication) {
        databaseExplorerService.setRecordActive(
                table,
                request.key(),
                request.active(),
                authentication.getName());
    }
}
