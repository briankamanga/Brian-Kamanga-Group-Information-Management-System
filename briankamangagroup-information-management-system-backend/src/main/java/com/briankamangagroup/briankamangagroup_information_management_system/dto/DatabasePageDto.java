package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.List;
import java.util.Map;

public record DatabasePageDto(
        List<Map<String, Object>> records,
        int page,
        int size,
        long totalElements) {
}
