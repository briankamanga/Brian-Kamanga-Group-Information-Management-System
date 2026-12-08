package com.briankamangagroup.briankamangagroup_information_management_system.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.briankamangagroup.briankamangagroup_information_management_system.entity.AppImportedTable;

public interface AppImportedTableRepository extends JpaRepository<AppImportedTable, Long> {
    boolean existsByDatabaseNameIgnoreCaseAndSchemaNameIgnoreCaseAndTableNameIgnoreCase(
            String databaseName,
            String schemaName,
            String tableName);
}
