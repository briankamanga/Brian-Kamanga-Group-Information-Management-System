package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.List;

public record DatabaseImportTargetDto(
        String currentDatabase,
        List<DatabaseTargetDto> databases) {
    public record DatabaseTargetDto(String name, List<String> schemas) {
    }
}
