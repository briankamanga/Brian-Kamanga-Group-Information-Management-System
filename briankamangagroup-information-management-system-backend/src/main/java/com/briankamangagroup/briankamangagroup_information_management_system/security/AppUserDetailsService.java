package com.briankamangagroup.briankamangagroup_information_management_system.security;

import java.util.ArrayList;
import java.util.Locale;
import java.util.stream.Collectors;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import com.briankamangagroup.briankamangagroup_information_management_system.repository.AppUserRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class AppUserDetailsService implements UserDetailsService {
    private final AppUserRepository appUserRepository;

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        var appUser = appUserRepository.findByUsernameIgnoreCase(username)
                .orElseThrow(() -> new UsernameNotFoundException("Invalid username or password"));

        var authorities = new ArrayList<SimpleGrantedAuthority>();
        appUser.getRoles().forEach(role -> {
            authorities.add(new SimpleGrantedAuthority(
                    "ROLE_" + role.getName().toUpperCase(Locale.ROOT)));
            role.getPermissions().stream()
                    .map(SimpleGrantedAuthority::new)
                    .forEach(authorities::add);
        });
        return User.withUsername(appUser.getUsername())
                .password(appUser.getPasswordHash())
                .disabled(!appUser.isEnabled())
                .authorities(authorities.stream().distinct().collect(Collectors.toList()))
                .build();
    }
}
