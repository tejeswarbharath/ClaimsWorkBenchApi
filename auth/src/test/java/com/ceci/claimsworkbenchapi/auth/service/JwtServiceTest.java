package com.ceci.claimsworkbenchapi.auth.service;

import com.ceci.claimsworkbenchapi.auth.config.JwtProperties;
import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtServiceTest {

    private static final String SECRET = "protectyou-claims-workbench-test-jwt-secret-key-2026-min32";
    private static final String OTHER_SECRET = "another-totally-different-jwt-secret-key-for-tamper-tests-2026";
    private static final String ISSUER = "claims-workbench-api-test";
    private static final long EXPIRATION_MINUTES = 60L;

    private final JwtService jwtService = new JwtService(new JwtProperties(SECRET, EXPIRATION_MINUTES, ISSUER));

    @Test
    void shouldGenerateTokenAndParseClaimsForUser() {
        UUID userId = UUID.randomUUID();
        UserAccount admin = UserAccount.builder()
                .id(userId)
                .name("Aarav Mehta")
                .email("admin@protectyou.insure")
                .passwordHash("hashed")
                .role(UserRole.ADMIN)
                .avatarUrl("https://api.dicebear.com/9.x/initials/svg?seed=AM")
                .build();

        String token = jwtService.generateToken(admin);
        AuthenticatedUser parsed = jwtService.parseToken(token);

        assertThat(token).isNotBlank();
        assertThat(token.split("\\.")).hasSize(3);
        assertThat(jwtService.getExpirationSeconds()).isEqualTo(EXPIRATION_MINUTES * 60L);
        assertThat(parsed.id()).isEqualTo(userId);
        assertThat(parsed.name()).isEqualTo("Aarav Mehta");
        assertThat(parsed.email()).isEqualTo("admin@protectyou.insure");
        assertThat(parsed.role()).isEqualTo(UserRole.ADMIN);
        assertThat(parsed.avatarUrl()).isEqualTo("https://api.dicebear.com/9.x/initials/svg?seed=AM");
    }

    @Test
    void shouldRejectTokenWithUnexpectedIssuer() {
        JwtService differentIssuerService = new JwtService(new JwtProperties(SECRET, EXPIRATION_MINUTES, "wrong-issuer"));
        UserAccount contributor = sampleContributor();

        String tokenFromWrongIssuer = differentIssuerService.generateToken(contributor);

        assertThatThrownBy(() -> jwtService.parseToken(tokenFromWrongIssuer))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void shouldRejectTamperedOrDifferentlySignedToken() {
        UserAccount contributor = sampleContributor();
        String validToken = jwtService.generateToken(contributor);

        String[] parts = validToken.split("\\.");
        String originalSignature = parts[2];
        char flipped = originalSignature.charAt(0) == 'a' ? 'b' : 'a';
        String tamperedToken = parts[0] + "." + parts[1] + "." + flipped + originalSignature.substring(1);

        assertThatThrownBy(() -> jwtService.parseToken(tamperedToken))
                .isInstanceOf(JwtException.class);

        JwtService differentSecretService = new JwtService(new JwtProperties(OTHER_SECRET, EXPIRATION_MINUTES, ISSUER));
        String differentlySignedToken = differentSecretService.generateToken(contributor);

        assertThatThrownBy(() -> jwtService.parseToken(differentlySignedToken))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void shouldRejectExpiredToken() {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        Instant issuedAt = Instant.now().minusSeconds(300);
        Instant expiredAt = Instant.now().minusSeconds(60);

        String expiredToken = Jwts.builder()
                .subject(UUID.randomUUID().toString())
                .issuer(ISSUER)
                .claim("email", "contributor@protectyou.insure")
                .claim("name", "Maya Lin")
                .claim("role", UserRole.CONTRIBUTOR.name())
                .claim("avatarUrl", "https://api.dicebear.com/9.x/initials/svg?seed=ML")
                .issuedAt(Date.from(issuedAt))
                .expiration(Date.from(expiredAt))
                .signWith(key)
                .compact();

        assertThatThrownBy(() -> jwtService.parseToken(expiredToken))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void shouldFailFastWhenSecretIsShorterThan32Bytes() {
        assertThatThrownBy(() -> new JwtService(new JwtProperties("too-short-secret", EXPIRATION_MINUTES, ISSUER)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("32 bytes");
    }

    private static UserAccount sampleContributor() {
        return UserAccount.builder()
                .id(UUID.randomUUID())
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hashed")
                .role(UserRole.CONTRIBUTOR)
                .avatarUrl("https://api.dicebear.com/9.x/initials/svg?seed=ML")
                .build();
    }
}
