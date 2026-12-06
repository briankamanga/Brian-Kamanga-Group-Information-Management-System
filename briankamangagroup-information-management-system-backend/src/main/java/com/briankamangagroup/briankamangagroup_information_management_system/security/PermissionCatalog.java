package com.briankamangagroup.briankamangagroup_information_management_system.security;

import java.util.Set;

public final class PermissionCatalog {
    public static final String DATABASE_READ = "database:read";
    public static final String DATABASE_CREATE = "database:create";
    public static final String DATABASE_UPDATE = "database:update";
    public static final String DATABASE_DELETE = "database:delete";
    public static final String USERS_READ = "users:read";
    public static final String USERS_CREATE = "users:create";
    public static final String USERS_UPDATE = "users:update";
    public static final String USERS_DELETE = "users:delete";
    public static final String USERS_RESET_PASSWORD = "users:reset-password";
    public static final String ROLES_READ = "roles:read";
    public static final String ROLES_CREATE = "roles:create";
    public static final String ROLES_UPDATE = "roles:update";
    public static final String ROLES_DELETE = "roles:delete";
    public static final String ROLES_ASSIGN_PERMISSIONS = "roles:assign-permissions";
    public static final String USERS_ASSIGN_ROLES = "users:assign-roles";

    private static final Set<String> ALL = Set.of(
            DATABASE_READ,
            DATABASE_CREATE,
            DATABASE_UPDATE,
            DATABASE_DELETE,
            USERS_READ,
            USERS_CREATE,
            USERS_UPDATE,
            USERS_DELETE,
            USERS_RESET_PASSWORD,
            ROLES_READ,
            ROLES_CREATE,
            ROLES_UPDATE,
            ROLES_DELETE,
            ROLES_ASSIGN_PERMISSIONS,
            USERS_ASSIGN_ROLES);

    private PermissionCatalog() {
    }

    public static Set<String> all() {
        return ALL;
    }
}
