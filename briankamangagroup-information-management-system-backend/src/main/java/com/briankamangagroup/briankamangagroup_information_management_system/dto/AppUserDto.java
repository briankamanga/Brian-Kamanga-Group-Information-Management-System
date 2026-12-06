package com.briankamangagroup.briankamangagroup_information_management_system.dto;

import java.util.Set;

public record AppUserDto(
        Long id,
        String username,
        boolean enabled,
        Set<String> roles) {
}
