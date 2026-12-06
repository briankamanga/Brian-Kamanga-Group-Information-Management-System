package com.briankamangagroup.briankamangagroup_information_management_system.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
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

import com.briankamangagroup.briankamangagroup_information_management_system.dto.DatabasePageDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.DatabaseTableDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.RecordActivationRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.RecordMutationRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.service.DatabaseExplorerService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/database")
@RequiredArgsConstructor
public class DatabaseExplorerController {
    private final DatabaseExplorerService databaseExplorerService;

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
