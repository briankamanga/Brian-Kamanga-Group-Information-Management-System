package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.Set;

public record AuthenticatedUserDto(
        String username,
        Set<String> roles,
        Set<String> permissions) {
}
