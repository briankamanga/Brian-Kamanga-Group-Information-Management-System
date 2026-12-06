package com.briankamangagroup.briankamangagroup_information_management_system.repository;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.briankamangagroup.briankamangagroup_information_management_system.entity.AppRole;

public interface AppRoleRepository extends JpaRepository<AppRole, Long> {
    Optional<AppRole> findByNameIgnoreCase(String name);
}
