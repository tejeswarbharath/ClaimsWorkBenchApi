package com.ceci.claimsworkbenchapi.auth.config;

import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.auth.seed-dummy-users", havingValue = "true", matchIfMissing = true)
public class DummyUserSeeder implements ApplicationRunner {

    private final UserAccountRepository userAccountRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        seedUserIfMissing(
                "Aarav Mehta",
                "admin@protectyou.insure",
                "Admin@123",
                UserRole.ADMIN,
                "https://api.dicebear.com/9.x/initials/svg?seed=AM"
        );
        seedUserIfMissing(
                "Maya Lin",
                "contributor@protectyou.insure",
                "Contributor@123",
                UserRole.CONTRIBUTOR,
                "https://api.dicebear.com/9.x/initials/svg?seed=ML"
        );
    }

    private void seedUserIfMissing(
            String name,
            String email,
            String rawPassword,
            UserRole role,
            String avatarUrl
    ) {
        if (userAccountRepository.existsByEmailIgnoreCase(email)) {
            return;
        }
        UserAccount account = UserAccount.builder()
                .name(name)
                .email(email)
                .passwordHash(passwordEncoder.encode(rawPassword))
                .role(role)
                .avatarUrl(avatarUrl)
                .build();
        userAccountRepository.save(account);
        log.info("Seeded dummy {} user: {}", role, email);
    }
}
