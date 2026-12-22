package com.ceci.claimsworkbenchapi.auth.service;

import com.ceci.claimsworkbenchapi.auth.config.JwtProperties;
import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.dto.LoginRequest;
import com.ceci.claimsworkbenchapi.auth.dto.LoginResponse;
import com.ceci.claimsworkbenchapi.auth.dto.UserProfileDto;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.mapper.AuthMapper;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.common.exception.UnauthorizedException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuthServiceTest {

    private static final String SECRET = "protectyou-claims-workbench-test-jwt-secret-key-2026-min32";
    private static final String ISSUER = "claims-workbench-api-test";

    private PasswordEncoder passwordEncoder;
    private JwtService jwtService;
    private AuthService authService;
    private UserAccount admin;
    private UserAccount contributor;

    @BeforeEach
    void setUp() {
        passwordEncoder = new BCryptPasswordEncoder();
        jwtService = new JwtService(new JwtProperties(SECRET, 60L, ISSUER));

        admin = UserAccount.builder()
                .id(UUID.randomUUID())
                .name("Aarav Mehta")
                .email("admin@protectyou.insure")
                .passwordHash(passwordEncoder.encode("Admin@123"))
                .role(UserRole.ADMIN)
                .avatarUrl("https://api.dicebear.com/9.x/initials/svg?seed=AM")
                .build();

        contributor = UserAccount.builder()
                .id(UUID.randomUUID())
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash(passwordEncoder.encode("Contributor@123"))
                .role(UserRole.CONTRIBUTOR)
                .avatarUrl("https://api.dicebear.com/9.x/initials/svg?seed=ML")
                .build();

        UserAccountRepository repository = stubRepository(List.of(admin, contributor));
        authService = new AuthService(repository, passwordEncoder, jwtService, new AuthMapper());
    }

    @Test
    void shouldVerifyBcryptCredentialsAndIssueJwtForValidUser() {
        LoginResponse response = authService.login(new LoginRequest("admin@protectyou.insure", "Admin@123"));

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresInSeconds()).isEqualTo(3600L);
        assertThat(response.user().id()).isEqualTo(admin.getId());
        assertThat(response.user().name()).isEqualTo("Aarav Mehta");
        assertThat(response.user().email()).isEqualTo("admin@protectyou.insure");
        assertThat(response.user().role()).isEqualTo(UserRole.ADMIN);
        assertThat(response.user().roleDisplayName()).isEqualTo("Admin");

        AuthenticatedUser parsed = jwtService.parseToken(response.accessToken());
        assertThat(parsed.id()).isEqualTo(admin.getId());
        assertThat(parsed.role()).isEqualTo(UserRole.ADMIN);
    }

    @Test
    void shouldNormalizeAndTrimEmailCaseInsensitivelyOnLogin() {
        LoginResponse response = authService.login(
                new LoginRequest("  CONTRIButor@ProtectYou.Insure  ", "Contributor@123")
        );

        assertThat(response.user().id()).isEqualTo(contributor.getId());
        assertThat(response.user().email()).isEqualTo("contributor@protectyou.insure");
        assertThat(response.user().role()).isEqualTo(UserRole.CONTRIBUTOR);
        assertThat(response.user().roleDisplayName()).isEqualTo("Contributor");
    }

    @Test
    void shouldThrow401UnauthorizedOnInvalidPassword() {
        assertThatThrownBy(() -> authService.login(new LoginRequest("admin@protectyou.insure", "WrongPass@123")))
                .isInstanceOf(UnauthorizedException.class)
                .satisfies(ex -> {
                    UnauthorizedException unauthorized = (UnauthorizedException) ex;
                    assertThat(unauthorized.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(unauthorized.getCode()).isEqualTo("UNAUTHORIZED");
                    assertThat(unauthorized.getMessage()).isEqualTo("Invalid email or password");
                });
    }

    @Test
    void shouldThrow401UnauthorizedWhenUserEmailNotFound() {
        assertThatThrownBy(() -> authService.login(new LoginRequest("unknown@protectyou.insure", "Admin@123")))
                .isInstanceOf(UnauthorizedException.class)
                .satisfies(ex -> {
                    UnauthorizedException unauthorized = (UnauthorizedException) ex;
                    assertThat(unauthorized.getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(unauthorized.getCode()).isEqualTo("UNAUTHORIZED");
                });
    }

    @Test
    void shouldLoadCurrentProfileOrThrow401WhenAccountMissing() {
        UserProfileDto profile = authService.getCurrentProfile(contributor.getId());

        assertThat(profile.id()).isEqualTo(contributor.getId());
        assertThat(profile.name()).isEqualTo("Maya Lin");
        assertThat(profile.role()).isEqualTo(UserRole.CONTRIBUTOR);
        assertThat(profile.roleDisplayName()).isEqualTo("Contributor");

        assertThatThrownBy(() -> authService.getCurrentProfile(UUID.randomUUID()))
                .isInstanceOf(UnauthorizedException.class)
                .satisfies(ex -> assertThat(((UnauthorizedException) ex).getStatus())
                        .isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    private static UserAccountRepository stubRepository(List<UserAccount> accounts) {
        return (UserAccountRepository) Proxy.newProxyInstance(
                UserAccountRepository.class.getClassLoader(),
                new Class<?>[]{UserAccountRepository.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            case "toString" -> "StubUserAccountRepository";
                            default -> null;
                        };
                    }
                    return switch (method.getName()) {
                        case "findByEmailIgnoreCase" -> accounts.stream()
                                .filter(user -> user.getEmail().equalsIgnoreCase((String) args[0]))
                                .findFirst();
                        case "findById" -> accounts.stream()
                                .filter(user -> Objects.equals(user.getId(), args[0]))
                                .findFirst();
                        case "existsByEmailIgnoreCase" -> accounts.stream()
                                .anyMatch(user -> user.getEmail().equalsIgnoreCase((String) args[0]));
                        default -> throw new UnsupportedOperationException("Unexpected repository call: " + method.getName());
                    };
                }
        );
    }
}
