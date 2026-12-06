package com.briankamangagroup.briankamangagroup_information_management_system.controller;

import java.util.List;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.briankamangagroup.briankamangagroup_information_management_system.dto.AppRoleDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.AppUserDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.CreateAppUserRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.NewPasswordRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.RoleMutationRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.UpdateAppUserRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.security.PermissionCatalog;
import com.briankamangagroup.briankamangagroup_information_management_system.service.AccountService;

import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/admin")
@RequiredArgsConstructor
public class AccountAdminController {
    private final AccountService accountService;

    @GetMapping("/users")
    @PreAuthorize("hasAuthority('" + PermissionCatalog.USERS_READ + "')")
    public List<AppUserDto> listUsers() {
        return accountService.listUsers();
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('" + PermissionCatalog.USERS_CREATE + "') and hasAuthority('" + PermissionCatalog.USERS_ASSIGN_ROLES + "')")
    public AppUserDto createUser(
            @RequestBody CreateAppUserRequest request,
            Authentication authentication) {
        return accountService.createUser(request, isSuperuser(authentication));
    }

    @PutMapping("/users/{id}")
    @PreAuthorize("hasAuthority('" + PermissionCatalog.USERS_UPDATE + "') and hasAuthority('" + PermissionCatalog.USERS_ASSIGN_ROLES + "')")
    public AppUserDto updateUser(
            @PathVariable Long id,
            @RequestBody UpdateAppUserRequest request,
            Authentication authentication) {
        return accountService.updateUser(
                id,
                request,
                authentication.getName(),
                isSuperuser(authentication));
    }

    @DeleteMapping("/users/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('" + PermissionCatalog.USERS_DELETE + "')")
    public void deleteUser(@PathVariable Long id, Authentication authentication) {
        accountService.deleteUser(id, authentication.getName());
    }

    @PostMapping("/users/{id}/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('" + PermissionCatalog.USERS_RESET_PASSWORD + "')")
    public void resetPassword(
            @PathVariable Long id,
            @RequestBody NewPasswordRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "New password is required");
        }
        accountService.resetPassword(id, request.newPassword());
    }

    @GetMapping("/roles")
    @PreAuthorize("hasAuthority('" + PermissionCatalog.ROLES_READ + "')")
    public List<AppRoleDto> listRoles() {
        return accountService.listRoles();
    }

    @GetMapping("/permissions")
    @PreAuthorize("hasAuthority('" + PermissionCatalog.ROLES_READ + "')")
    public Set<String> listPermissions() {
        return PermissionCatalog.all();
    }

    @PostMapping("/roles")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('" + PermissionCatalog.ROLES_CREATE + "') and hasAuthority('" + PermissionCatalog.ROLES_ASSIGN_PERMISSIONS + "')")
    public AppRoleDto createRole(@RequestBody RoleMutationRequest request) {
        return accountService.createRole(request);
    }

    @PutMapping("/roles/{id}")
    @PreAuthorize("hasAuthority('" + PermissionCatalog.ROLES_UPDATE + "') and hasAuthority('" + PermissionCatalog.ROLES_ASSIGN_PERMISSIONS + "')")
    public AppRoleDto updateRole(
            @PathVariable Long id,
            @RequestBody RoleMutationRequest request) {
        return accountService.updateRole(id, request);
    }

    @DeleteMapping("/roles/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('" + PermissionCatalog.ROLES_DELETE + "')")
    public void deleteRole(@PathVariable Long id) {
        accountService.deleteRole(id);
    }

    private boolean isSuperuser(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> authority.getAuthority().equals("ROLE_SUPER_USER_ROLE"));
    }
}
