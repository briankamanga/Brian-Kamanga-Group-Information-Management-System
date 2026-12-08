package com.briankamangagroup.briankamangagroup_information_management_system.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "app_imported_table", uniqueConstraints = @UniqueConstraint(
        name = "uq_app_imported_table_database_schema_table",
        columnNames = {"database_name", "schema_name", "table_name"}))
@Getter
@Setter
@NoArgsConstructor
public class AppImportedTable {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "database_name", length = 128)
    private String databaseName;

    @Column(name = "schema_name", nullable = false, length = 128)
    private String schemaName;

    @Column(name = "table_name", nullable = false, length = 128)
    private String tableName;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;
}
