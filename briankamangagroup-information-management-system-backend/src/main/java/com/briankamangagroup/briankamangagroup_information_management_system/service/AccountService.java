package com.briankamangagroup.briankamangagroup_information_management_system.service;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import com.briankamangagroup.briankamangagroup_information_management_system.dto.AppRoleDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.AppUserDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.AuthenticatedUserDto;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.CreateAppUserRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.RoleMutationRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.UpdateAppUserRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.entity.AppRole;
import com.briankamangagroup.briankamangagroup_information_management_system.entity.AppUser;
import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppRoleRepository;
import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppUserRepository;
import com.briankamangagroup.briankamangagroup_information_management_system.security.PermissionCatalog;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AccountService {
    public static final String SUPER_USER_ROLE = "super_user_role";

    private static final Pattern USERNAME_PATTERN = Pattern.compile("[a-zA-Z0-9._@-]{3,100}");
    private static final Pattern ROLE_NAME_PATTERN = Pattern.compile("[a-z][a-z0-9_]{2,49}");

    private final AppUserRepository userRepository;
    private final AppRoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional(readOnly = true)
    public AuthenticatedUserDto currentUser(String username) {
        AppUser user = requireUser(username);
        Set<String> roles = new TreeSet<>();
        Set<String> permissions = new TreeSet<>();
        for (AppRole role : user.getRoles()) {
            roles.add(role.getName());
            permissions.addAll(role.getPermissions());
        }
        return new AuthenticatedUserDto(user.getUsername(), roles, permissions);
    }

    @Transactional(readOnly = true)
    public List<AppUserDto> listUsers() {
        return userRepository.findAll().stream()
                .map(this::toUserDto)
                .sorted((left, right) -> left.username().compareToIgnoreCase(right.username()))
                .toList();
    }

    @Transactional
    public AppUserDto createUser(CreateAppUserRequest request, boolean actorIsSuperuser) {
        if (request == null) throw badRequest("User details are required");
        String username = normalizeUsername(request.username());
        validateUsername(username);
        if (userRepository.findByUsernameIgnoreCase(username).isPresent()) {
            throw conflict("Username is already in use");
        }
        validatePassword(request.password());

        AppUser user = new AppUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setEnabled(true);
        user.setCreatedAt(LocalDateTime.now());
        user.setRoles(resolveRoles(request.roleIds(), actorIsSuperuser));
        return toUserDto(userRepository.save(user));
    }

    @Transactional
    public AppUserDto updateUser(
            Long id,
            UpdateAppUserRequest request,
            String actor,
            boolean actorIsSuperuser) {
        if (request == null) throw badRequest("User details are required");
        AppUser user = requireUser(id);
        String username = normalizeUsername(request.username());
        validateUsername(username);
        userRepository.findByUsernameIgnoreCase(username)
                .filter(existing -> !existing.getId().equals(id))
                .ifPresent(existing -> {
                    throw conflict("Username is already in use");
                });
        Set<AppRole> roles = resolveRoles(request.roleIds(), actorIsSuperuser);

        if (user.getUsername().equalsIgnoreCase(actor) && !user.getUsername().equals(username)) {
            throw conflict("You cannot rename your own account while signed in");
        }
        if (isSuperUser(user) && !actorIsSuperuser) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only a superuser can modify another superuser account");
        }
        if (user.getUsername().equalsIgnoreCase(actor)
                && (!request.enabled() || roles.stream().noneMatch(this::isSuperUserRole))) {
            throw conflict("You cannot disable or remove the superuser role from your own account");
        }
        if (isEnabledSuperUser(user) && (!request.enabled() || roles.stream().noneMatch(this::isSuperUserRole))
                && countOtherEnabledSuperUsers(user.getId()) == 0) {
            throw conflict("At least one enabled superuser account must remain");
        }

        user.setUsername(username);
        user.setEnabled(request.enabled());
        user.setRoles(roles);
        return toUserDto(userRepository.save(user));
    }

    @Transactional
    public void deleteUser(Long id, String actor) {
        AppUser user = requireUser(id);
        if (user.getUsername().equalsIgnoreCase(actor)) {
            throw conflict("You cannot delete your own account");
        }
        if (isEnabledSuperUser(user) && countOtherEnabledSuperUsers(user.getId()) == 0) {
            throw conflict("At least one enabled superuser account must remain");
        }
        userRepository.delete(user);
    }

    @Transactional
    public void resetPassword(Long id, String newPassword) {
        validatePassword(newPassword);
        AppUser user = requireUser(id);
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);
    }

    @Transactional
    public void changePassword(String username, String currentPassword, String newPassword) {
        AppUser user = requireUser(username);
        if (currentPassword == null || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Current password is incorrect");
        }
        validatePassword(newPassword);
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a different password");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);
    }

    @Transactional(readOnly = true)
    public List<AppRoleDto> listRoles() {
        return roleRepository.findAll().stream()
                .map(this::toRoleDto)
                .sorted((left, right) -> left.name().compareToIgnoreCase(right.name()))
                .toList();
    }

    @Transactional
    public AppRoleDto createRole(RoleMutationRequest request) {
        if (request == null) throw badRequest("Role details are required");
        AppRole role = new AppRole();
        applyRoleRequest(role, request, true);
        return toRoleDto(roleRepository.save(role));
    }

    @Transactional
    public AppRoleDto updateRole(Long id, RoleMutationRequest request) {
        if (request == null) throw badRequest("Role details are required");
        AppRole role = requireRole(id);
        if (isSuperUserRole(role)) {
            throw conflict("The superuser role and its full permissions are protected");
        }
        applyRoleRequest(role, request, false);
        return toRoleDto(roleRepository.save(role));
    }

    @Transactional
    public void deleteRole(Long id) {
        AppRole role = requireRole(id);
        if (isSuperUserRole(role)) {
            throw conflict("The superuser role cannot be deleted");
        }
        for (AppUser user : userRepository.findAll()) {
            if (user.getRoles().removeIf(assigned -> assigned.getId().equals(id))) {
                userRepository.save(user);
            }
        }
        roleRepository.delete(role);
    }

    private void applyRoleRequest(AppRole role, RoleMutationRequest request, boolean creating) {
        String name = request.name() == null ? "" : request.name().trim().toLowerCase(Locale.ROOT);
        if (!ROLE_NAME_PATTERN.matcher(name).matches() || SUPER_USER_ROLE.equals(name)) {
            throw badRequest("Role names must start with a letter, contain only lowercase letters, numbers, and underscores, and cannot use the reserved superuser name");
        }
        roleRepository.findByNameIgnoreCase(name)
                .filter(existing -> creating || !existing.getId().equals(role.getId()))
                .ifPresent(existing -> {
                    throw conflict("Role name is already in use");
                });
        if (request.description() != null && request.description().length() > 255) {
            throw badRequest("Role descriptions must be 255 characters or fewer");
        }
        Set<String> permissions = request.permissions() == null
                ? Set.of()
                : new LinkedHashSet<>(request.permissions());
        Set<String> unknown = new LinkedHashSet<>(permissions);
        unknown.removeAll(PermissionCatalog.all());
        if (!unknown.isEmpty()) {
            throw badRequest("Unknown permissions: " + String.join(", ", unknown));
        }
        role.setName(name);
        role.setDescription(request.description());
        role.setPermissions(permissions);
    }

    private Set<AppRole> resolveRoles(Set<Long> ids, boolean actorIsSuperuser) {
        if (ids == null || ids.isEmpty()) return new LinkedHashSet<>();
        List<AppRole> roles = roleRepository.findAllById(ids);
        if (roles.size() != ids.size()) {
            throw badRequest("One or more selected roles do not exist");
        }
        if (!actorIsSuperuser && roles.stream().anyMatch(this::isSuperUserRole)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only a superuser can assign the protected superuser role");
        }
        return new LinkedHashSet<>(roles);
    }

    private long countOtherEnabledSuperUsers(Long excludedId) {
        return userRepository.findAll().stream()
                .filter(AppUser::isEnabled)
                .filter(user -> !user.getId().equals(excludedId))
                .filter(this::isSuperUser)
                .count();
    }

    private boolean isEnabledSuperUser(AppUser user) {
        return user.isEnabled() && isSuperUser(user);
    }

    private boolean isSuperUser(AppUser user) {
        return user.getRoles().stream().anyMatch(this::isSuperUserRole);
    }

    private boolean isSuperUserRole(AppRole role) {
        return SUPER_USER_ROLE.equalsIgnoreCase(role.getName());
    }

    private AppUserDto toUserDto(AppUser user) {
        Set<String> roles = new TreeSet<>();
        user.getRoles().forEach(role -> roles.add(role.getName()));
        return new AppUserDto(user.getId(), user.getUsername(), user.isEnabled(), roles);
    }

    private AppRoleDto toRoleDto(AppRole role) {
        return new AppRoleDto(
                role.getId(),
                role.getName(),
                role.getDescription(),
                new TreeSet<>(role.getPermissions()));
    }

    private AppUser requireUser(String username) {
        return userRepository.findByUsernameIgnoreCase(username)
                .orElseThrow(() -> notFound("User not found"));
    }

    private AppUser requireUser(Long id) {
        return userRepository.findById(id).orElseThrow(() -> notFound("User not found"));
    }

    private AppRole requireRole(Long id) {
        return roleRepository.findById(id).orElseThrow(() -> notFound("Role not found"));
    }

    private String normalizeUsername(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    private void validateUsername(String username) {
        if (!USERNAME_PATTERN.matcher(username).matches()) {
            throw badRequest("Usernames must be 3 to 100 characters and use letters, numbers, dots, underscores, @, or hyphens");
        }
    }

    private void validatePassword(String password) {
        if (password == null || password.length() < 12 || password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw badRequest("Passwords must be at least 12 characters and no more than 72 UTF-8 bytes");
        }
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    private static ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
