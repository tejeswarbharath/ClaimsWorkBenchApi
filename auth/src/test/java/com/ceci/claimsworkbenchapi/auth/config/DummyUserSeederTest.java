package com.ceci.claimsworkbenchapi.auth.config;

import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class DummyUserSeederTest {

    @Test
    void shouldSeedAdminAndContributorIdempotentlyWithBcryptPasswords() {
        List<UserAccount> store = new ArrayList<>();
        UserAccountRepository repository = inMemoryRepository(store);
        PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
        DummyUserSeeder seeder = new DummyUserSeeder(repository, passwordEncoder);

        seeder.run(new DefaultApplicationArguments());
        seeder.run(new DefaultApplicationArguments());

        assertThat(store).hasSize(2);

        UserAccount admin = store.stream()
                .filter(user -> "admin@protectyou.insure".equals(user.getEmail()))
                .findFirst()
                .orElseThrow();
        assertThat(admin.getRole()).isEqualTo(UserRole.ADMIN);
        assertThat(admin.getName()).isEqualTo("Aarav Mehta");
        assertThat(passwordEncoder.matches("Admin@123", admin.getPasswordHash())).isTrue();

        UserAccount contributor = store.stream()
                .filter(user -> "contributor@protectyou.insure".equals(user.getEmail()))
                .findFirst()
                .orElseThrow();
        assertThat(contributor.getRole()).isEqualTo(UserRole.CONTRIBUTOR);
        assertThat(contributor.getName()).isEqualTo("Maya Lin");
        assertThat(passwordEncoder.matches("Contributor@123", contributor.getPasswordHash())).isTrue();
    }

    private static UserAccountRepository inMemoryRepository(List<UserAccount> store) {
        return (UserAccountRepository) Proxy.newProxyInstance(
                UserAccountRepository.class.getClassLoader(),
                new Class<?>[]{UserAccountRepository.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            case "toString" -> "InMemoryUserAccountRepository";
                            default -> null;
                        };
                    }
                    return switch (method.getName()) {
                        case "existsByEmailIgnoreCase" -> store.stream()
                                .anyMatch(user -> user.getEmail().equalsIgnoreCase((String) args[0]));
                        case "save" -> {
                            UserAccount account = (UserAccount) args[0];
                            if (account.getId() == null) {
                                account.setId(UUID.randomUUID());
                            }
                            store.add(account);
                            yield account;
                        }
                        default -> throw new UnsupportedOperationException("Unexpected repository call: " + method.getName());
                    };
                }
        );
    }
}
