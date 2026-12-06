package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.Set;

public record CreateAppUserRequest(
        String username,
        String password,
        Set<Long> roleIds) {
}
