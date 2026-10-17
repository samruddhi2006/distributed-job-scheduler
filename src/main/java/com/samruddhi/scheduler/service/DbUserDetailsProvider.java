package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.AppUser;
import com.samruddhi.scheduler.repository.AppUserRepository;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * Loads HTTP Basic credentials from the DB (V9). Deliberately NOT a
 * {@code UserDetailsService} bean: SecurityConfig owns the single
 * UserDetailsService bean and delegates here when this component exists
 * (the real app); controller-slice tests have no DB, so the same bean falls
 * back to property-based admin credentials there.
 */
@Service
public class DbUserDetailsProvider {

    private final AppUserRepository users;

    public DbUserDetailsProvider(AppUserRepository users) {
        this.users = users;
    }

    public UserDetails loadByUsername(String username) {
        AppUser user = users.findByUsernameIgnoreCase(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));
        return User.withUsername(user.getUsername())
                .password(user.getPasswordHash())
                .roles(user.getRole().name())
                .disabled(!Boolean.TRUE.equals(user.getEnabled()))
                .build();
    }
}
