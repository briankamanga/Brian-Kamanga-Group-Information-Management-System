package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.Map;

public record RecordMutationRequest(
        Map<String, Object> key,
        Map<String, Object> values) {
}
