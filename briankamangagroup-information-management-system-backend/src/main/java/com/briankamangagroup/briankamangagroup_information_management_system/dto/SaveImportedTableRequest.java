package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.List;

public record SaveImportedTableRequest(
        String database,
        String schema,
        String table,
        List<String> columns,
        List<List<String>> rows,
        String sourceFileName,
        String sourceFilePath,
        List<String> keyColumns,
        List<Boolean> activeStates,
        boolean deleteMissing,
        List<List<String>> confirmedMissingKeys) {

    public SaveImportedTableRequest(
            String database,
            String schema,
            String table,
            List<String> columns,
            List<List<String>> rows) {
        this(database, schema, table, columns, rows, null, null, null, null, false, null);
    }
}
