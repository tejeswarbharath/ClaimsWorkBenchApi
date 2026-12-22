package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.auth.config.JwtProperties;
import com.ceci.claimsworkbenchapi.auth.config.SecurityConfig;
import com.ceci.claimsworkbenchapi.auth.controller.AuthController;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.mapper.AuthMapper;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.AuthService;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.auth.service.JwtService;
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import com.jayway.jsonpath.JsonPath;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextTestExecutionListener;
import org.springframework.test.context.web.ServletTestExecutionListener;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import javax.crypto.SecretKey;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = AuthController.class)
@ActiveProfiles("test")
@Import({
        SecurityConfig.class,
        GlobalExceptionHandler.class,
        JwtService.class,
        AuthService.class,
        CurrentUserProvider.class,
        AuthMapper.class,
        AuthControllerWebMvcTest.StubConfig.class
})
@TestExecutionListeners(
        listeners = {
                ServletTestExecutionListener.class,
                DependencyInjectionTestExecutionListener.class,
                DirtiesContextTestExecutionListener.class
        },
        mergeMode = TestExecutionListeners.MergeMode.REPLACE_DEFAULTS
)
class AuthControllerWebMvcTest {

    private static final UUID ADMIN_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CONTRIBUTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtProperties jwtProperties;

    @Test
    void shouldPermitPostLoginForAdminAndContributorAccounts() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "admin@protectyou.insure",
                                  "password": "Admin@123"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken", notNullValue()))
                .andExpect(jsonPath("$.tokenType", is("Bearer")))
                .andExpect(jsonPath("$.expiresInSeconds", is(3600)))
                .andExpect(jsonPath("$.user.id", is(ADMIN_ID.toString())))
                .andExpect(jsonPath("$.user.name", is("Aarav Mehta")))
                .andExpect(jsonPath("$.user.email", is("admin@protectyou.insure")))
                .andExpect(jsonPath("$.user.role", is("ADMIN")))
                .andExpect(jsonPath("$.user.roleDisplayName", is("Admin")));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "CONTRIBUTOR@PROTECTYOU.INSURE",
                                  "password": "Contributor@123"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id", is(CONTRIBUTOR_ID.toString())))
                .andExpect(jsonPath("$.user.email", is("contributor@protectyou.insure")))
                .andExpect(jsonPath("$.user.role", is("CONTRIBUTOR")))
                .andExpect(jsonPath("$.user.roleDisplayName", is("Contributor")));
    }

    @Test
    void shouldReturnConsistent401And400ApiErrorsForInvalidLoginRequests() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "admin@protectyou.insure",
                                  "password": "WrongPassword"
                                }
                                """))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.error", is("Unauthorized")))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.message", is("Invalid email or password")))
                .andExpect(jsonPath("$.path", is("/api/auth/login")))
                .andExpect(jsonPath("$.fieldErrors", empty()));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "not-an-email",
                                  "password": ""
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status", is(400)))
                .andExpect(jsonPath("$.code", is("VALIDATION_ERROR")))
                .andExpect(jsonPath("$.path", is("/api/auth/login")))
                .andExpect(jsonPath("$.fieldErrors", hasSize(2)));
    }

    @Test
    void shouldReturnConsistent401ApiErrorForUnauthenticatedAndInvalidBearerCallsOnMe() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.timestamp", notNullValue()))
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.error", is("Unauthorized")))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.message", is("Authentication is required to access this resource")))
                .andExpect(jsonPath("$.path", is("/api/auth/me")))
                .andExpect(jsonPath("$.fieldErrors", empty()));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer "))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.path", is("/api/auth/me")));

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.error", is("Unauthorized")))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.message", is("Invalid or expired authentication token")))
                .andExpect(jsonPath("$.path", is("/api/auth/me")))
                .andExpect(jsonPath("$.fieldErrors", empty()));

        SecretKey key = Keys.hmacShaKeyFor(jwtProperties.secret().getBytes(StandardCharsets.UTF_8));
        String expiredToken = Jwts.builder()
                .subject(ADMIN_ID.toString())
                .issuer(jwtProperties.issuer())
                .claim("email", "admin@protectyou.insure")
                .claim("name", "Aarav Mehta")
                .claim("role", UserRole.ADMIN.name())
                .issuedAt(Date.from(Instant.now().minusSeconds(300)))
                .expiration(Date.from(Instant.now().minusSeconds(60)))
                .signWith(key)
                .compact();

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")))
                .andExpect(jsonPath("$.message", is("Invalid or expired authentication token")))
                .andExpect(jsonPath("$.path", is("/api/auth/me")));
    }

    @Test
    void shouldResolveAuthenticatedUserProfileFromValidBearerToken() throws Exception {
        MvcResult adminLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "admin@protectyou.insure",
                                  "password": "Admin@123"
                                }
                                """))
                .andExpect(status().isOk())
                .andReturn();

        String adminToken = JsonPath.read(adminLogin.getResponse().getContentAsString(), "$.accessToken");

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(ADMIN_ID.toString())))
                .andExpect(jsonPath("$.name", is("Aarav Mehta")))
                .andExpect(jsonPath("$.email", is("admin@protectyou.insure")))
                .andExpect(jsonPath("$.role", is("ADMIN")))
                .andExpect(jsonPath("$.roleDisplayName", is("Admin")));

        MvcResult contributorLogin = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "contributor@protectyou.insure",
                                  "password": "Contributor@123"
                                }
                                """))
                .andExpect(status().isOk())
                .andReturn();

        String contributorToken = JsonPath.read(contributorLogin.getResponse().getContentAsString(), "$.accessToken");

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id", is(CONTRIBUTOR_ID.toString())))
                .andExpect(jsonPath("$.name", is("Maya Lin")))
                .andExpect(jsonPath("$.email", is("contributor@protectyou.insure")))
                .andExpect(jsonPath("$.role", is("CONTRIBUTOR")))
                .andExpect(jsonPath("$.roleDisplayName", is("Contributor")));
    }

    @Test
    void shouldHandleCorsPreflightForConfiguredOrigin() throws Exception {
        mockMvc.perform(options("/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "http://localhost:4200")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Content-Type, Authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:4200"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true"))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, containsString("POST")));
    }

    @TestConfiguration
    static class StubConfig {

        @Bean
        UserAccountRepository userAccountRepository(PasswordEncoder passwordEncoder) {
            List<UserAccount> accounts = List.of(
                    UserAccount.builder()
                            .id(ADMIN_ID)
                            .name("Aarav Mehta")
                            .email("admin@protectyou.insure")
                            .passwordHash(passwordEncoder.encode("Admin@123"))
                            .role(UserRole.ADMIN)
                            .avatarUrl("https://api.dicebear.com/9.x/initials/svg?seed=AM")
                            .build(),
                    UserAccount.builder()
                            .id(CONTRIBUTOR_ID)
                            .name("Maya Lin")
                            .email("contributor@protectyou.insure")
                            .passwordHash(passwordEncoder.encode("Contributor@123"))
                            .role(UserRole.CONTRIBUTOR)
                            .avatarUrl("https://api.dicebear.com/9.x/initials/svg?seed=ML")
                            .build()
            );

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
                            default -> throw new UnsupportedOperationException(
                                    "Unexpected UserAccountRepository method: " + method.getName()
                            );
                        };
                    }
            );
        }
    }
}
