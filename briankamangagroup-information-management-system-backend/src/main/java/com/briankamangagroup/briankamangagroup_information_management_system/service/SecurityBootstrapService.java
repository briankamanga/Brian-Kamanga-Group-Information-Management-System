package com.briankamangagroup.briankamangagroup_information_management_system.service;

import java.time.LocalDateTime;
import java.util.LinkedHashSet;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.briankamangagroup.briankamangagroup_information_management_system.entity.AppRole;
import com.briankamangagroup.briankamangagroup_information_management_system.entity.AppUser;
import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppRoleRepository;
import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppUserRepository;
import com.briankamangagroup.briankamangagroup_information_management_system.security.PermissionCatalog;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class SecurityBootstrapService implements ApplicationRunner {
    private final AppUserRepository userRepository;
    private final AppRoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${app.security.bootstrap-admin-username:}")
    private String bootstrapUsername;

    @Value("${app.security.bootstrap-admin-password:}")
    private String bootstrapPassword;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        AppRole superRole = roleRepository.findByNameIgnoreCase(AccountService.SUPER_USER_ROLE)
                .orElseGet(() -> {
                    AppRole role = new AppRole();
                    role.setName(AccountService.SUPER_USER_ROLE);
                    role.setDescription("Built-in role with every application permission");
                    return role;
                });
        superRole.setPermissions(new LinkedHashSet<>(PermissionCatalog.all()));
        superRole = roleRepository.save(superRole);

        if (userRepository.count() != 0) return;
        if (bootstrapUsername == null || bootstrapUsername.isBlank()
                || bootstrapPassword == null || bootstrapPassword.isBlank()) {
            throw new IllegalStateException(
                    "No application users exist. Set BOOTSTRAP_ADMIN_USERNAME and BOOTSTRAP_ADMIN_PASSWORD to create the initial superuser.");
        }
        String normalizedUsername = bootstrapUsername.trim().toLowerCase(java.util.Locale.ROOT);
        if (!java.util.regex.Pattern.compile("[a-zA-Z0-9._@-]{3,100}").matcher(normalizedUsername).matches()) {
            throw new IllegalStateException("The bootstrap username must be 3 to 100 supported username characters.");
        }
        if (bootstrapPassword.length() < 12
                || bootstrapPassword.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("The bootstrap password must be at least 12 characters and no more than 72 UTF-8 bytes.");
        }

        AppUser admin = new AppUser();
        admin.setUsername(normalizedUsername);
        admin.setPasswordHash(passwordEncoder.encode(bootstrapPassword));
        admin.setEnabled(true);
        admin.setCreatedAt(LocalDateTime.now());
        admin.setRoles(new LinkedHashSet<>(java.util.Set.of(superRole)));
        userRepository.save(admin);
    }
}
