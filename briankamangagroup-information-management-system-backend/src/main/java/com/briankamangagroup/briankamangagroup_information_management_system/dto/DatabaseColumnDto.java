package com.briankamangagroup.briankamangagroup_information_management_system.dto;

public record DatabaseColumnDto(
        String name,
        String type,
        boolean nullable,
        boolean generated,
        boolean primaryKey,
        boolean hasDefault) {
}
