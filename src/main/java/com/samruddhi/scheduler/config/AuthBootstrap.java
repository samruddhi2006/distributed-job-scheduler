package com.samruddhi.scheduler.config;

import com.samruddhi.scheduler.entity.AppRole;
import com.samruddhi.scheduler.entity.AppUser;
import com.samruddhi.scheduler.repository.AppUserRepository;
import com.samruddhi.scheduler.service.AuditService;
import com.samruddhi.scheduler.service.TokenService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Seeds the environment-provisioned admin (APP_ADMIN_USER / APP_ADMIN_PASS)
 * into app_users on first boot — the root account every deployment starts
 * with. After seeding, the database is authoritative: changing the env
 * password does NOT change the login password (use the in-app change-password
 * or the documented break-glass reset below).
 *
 * <p>Break-glass recovery: set {@code app.auth.admin-reset-on-boot=true} and
 * restart to force the env admin's password back to APP_ADMIN_PASS (revoking
 * its sessions). Turn the flag off again afterwards.
 *
 * <p>Scheduler-side only: workers never authenticate humans.
 */
@Component
@Profile("!worker")
public class AuthBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AuthBootstrap.class);

    private final AppUserRepository users;
    private final PasswordEncoder encoder;
    private final TokenService tokens;
    private final AuditService audit;
    private final String adminUser;
    private final String adminPass;
    private final boolean resetOnBoot;

    public AuthBootstrap(AppUserRepository users, PasswordEncoder encoder, TokenService tokens,
                         AuditService audit,
                         @Value("${spring.security.user.name:admin}") String adminUser,
                         @Value("${spring.security.user.password:admin123}") String adminPass,
                         @Value("${app.auth.admin-reset-on-boot:false}") boolean resetOnBoot) {
        this.users = users;
        this.encoder = encoder;
        this.tokens = tokens;
        this.audit = audit;
        this.adminUser = adminUser;
        this.adminPass = adminPass;
        this.resetOnBoot = resetOnBoot;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.count() == 0) {
            AppUser admin = users.save(AppUser.builder()
                    .username(adminUser)
                    .passwordHash(encoder.encode(adminPass))
                    .role(AppRole.ADMIN)
                    .enabled(true)
                    .build());
            audit.audit("system", "user.seed", "user", admin.getId(),
                    "username=" + adminUser + " role=ADMIN (from APP_ADMIN_USER/APP_ADMIN_PASS)");
            log.info("Seeded admin account '{}' from environment (role ADMIN)", adminUser);
            return;
        }
        if (resetOnBoot) {
            users.findByUsernameIgnoreCase(adminUser).ifPresent(admin -> {
                admin.setPasswordHash(encoder.encode(adminPass));
                admin.setEnabled(true);
                users.save(admin);
                tokens.revokeAllForUser(admin.getId());
                audit.audit("system", "user.admin_reset", "user", admin.getId(),
                        "username=" + adminUser + " (app.auth.admin-reset-on-boot)");
                log.warn("ADMIN RESET: password for '{}' forced back to APP_ADMIN_PASS and all its "
                        + "sessions revoked. Disable app.auth.admin-reset-on-boot now.", adminUser);
            });
        }
    }
}
