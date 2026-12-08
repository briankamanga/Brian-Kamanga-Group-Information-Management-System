package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.List;

public record ImportedFileTableDto(
        String name,
        List<String> columns,
        List<List<String>> rows) {
}
