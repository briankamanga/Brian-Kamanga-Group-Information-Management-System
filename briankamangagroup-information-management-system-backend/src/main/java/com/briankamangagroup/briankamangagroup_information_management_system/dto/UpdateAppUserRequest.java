package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.Set;

public record UpdateAppUserRequest(
        String username,
        boolean enabled,
        Set<Long> roleIds) {
}
