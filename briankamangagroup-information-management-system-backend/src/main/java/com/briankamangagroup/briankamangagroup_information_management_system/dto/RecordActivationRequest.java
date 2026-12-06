package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.Map;

public record RecordActivationRequest(
        Map<String, Object> key,
        boolean active) {
}
