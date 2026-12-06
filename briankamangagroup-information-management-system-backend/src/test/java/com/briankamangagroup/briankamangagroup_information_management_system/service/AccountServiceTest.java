package com.briankamangagroup.briankamangagroup_information_management_system.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import com.briankamangagroup.briankamangagroup_information_management_system.dto.CreateAppUserRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.dto.RoleMutationRequest;
import com.briankamangagroup.briankamangagroup_information_management_system.entity.AppRole;
import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppRoleRepository;
import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppUserRepository;

class AccountServiceTest {
    @Test
    void onlySuperusersCanAssignTheProtectedSuperuserRole() {
        AppUserRepository users = mock(AppUserRepository.class);
        AppRoleRepository roles = mock(AppRoleRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        AppRole superRole = new AppRole();
        superRole.setId(1L);
        superRole.setName(AccountService.SUPER_USER_ROLE);
        when(users.findByUsernameIgnoreCase("newuser")).thenReturn(Optional.empty());
        when(roles.findAllById(Set.of(1L))).thenReturn(List.of(superRole));

        AccountService service = new AccountService(users, roles, passwordEncoder);
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.createUser(
                        new CreateAppUserRequest("newuser", "a-unique-password-long-enough", Set.of(1L)),
                        false));

        assertEquals(HttpStatus.FORBIDDEN, exception.getStatusCode());
        verify(passwordEncoder).encode("a-unique-password-long-enough");
    }

    @Test
    void protectsTheBuiltInSuperuserRoleFromChanges() {
        AppUserRepository users = mock(AppUserRepository.class);
        AppRoleRepository roles = mock(AppRoleRepository.class);
        PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
        AppRole superRole = new AppRole();
        superRole.setId(1L);
        superRole.setName(AccountService.SUPER_USER_ROLE);
        when(roles.findById(1L)).thenReturn(Optional.of(superRole));

        AccountService service = new AccountService(users, roles, passwordEncoder);
        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.updateRole(
                        1L,
                        new RoleMutationRequest(
                                AccountService.SUPER_USER_ROLE,
                                "Protected role",
                                Set.of())));

        assertEquals(HttpStatus.CONFLICT, exception.getStatusCode());
        verify(roles).findById(1L);
    }
}
