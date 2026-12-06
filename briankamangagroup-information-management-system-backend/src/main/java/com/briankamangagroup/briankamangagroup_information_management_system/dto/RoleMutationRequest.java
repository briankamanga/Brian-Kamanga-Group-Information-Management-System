package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.Set;

public record RoleMutationRequest(
        String name,
        String description,
        Set<String> permissions) {
}
