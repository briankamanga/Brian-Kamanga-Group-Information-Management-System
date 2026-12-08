package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.List;

public record SavedImportedTableDto(
        String database,
        String schema,
        String table,
        int rowsInserted,
        int rowsUpdated,
        int rowsUnchanged,
        int rowsDeleted,
        List<String> columnsAdded) {
}
