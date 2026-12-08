package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.List;

public record ImportedTablePreviewDto(
        int rowsToInsert,
        int rowsUnchanged,
        int rowsToUpdate,
        List<String> columns,
        List<List<String>> missingRecords) {
}
