package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.List;

public record DatabaseTableDto(
        String id,
        String schema,
        String name,
        boolean writable,
        boolean activationSupported,
        List<String> primaryKeys,
        List<DatabaseColumnDto> columns) {
}
