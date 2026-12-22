package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.cache.CacheConfig;
import com.ceci.claimsworkbenchapi.common.cache.OwnerScopedCacheEvictor;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.ceci.claimsworkbenchapi.documents.dto.ClaimDocumentDto;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.mapper.ClaimDocumentMapper;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimDocumentCachingTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @TempDir
    static Path tempDir;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void cachesDocumentListPerOwnerIsolatesCrossUserAccessAndEvictsOnUpload() {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(DocCacheConfig.class)) {
            ClaimDocumentService service = context.getBean(ClaimDocumentService.class);
            InMemoryDocBackend backend = context.getBean(InMemoryDocBackend.class);

            authenticateAs(backend.owner);
            assertThat(service.listDocuments(backend.claim.getId())).isEmpty();
            assertThat(service.listDocuments(backend.claim.getId())).isEmpty();
            assertThat(backend.listQueries.get()).isEqualTo(1);

            authenticateAs(backend.other);
            assertThat(service.listDocuments(backend.claim.getId())).isEmpty();
            assertThat(backend.listQueries.get()).isEqualTo(2);
            assertThatThrownBy(() -> service.listDocuments(UUID.randomUUID()))
                    .isInstanceOf(ResourceNotFoundException.class);

            // Upload mutates claim documents and evicts documents::list cache entries for BOTH owner and Admin
            authenticateAs(backend.owner);
            service.uploadDocument(
                    backend.claim.getId(),
                    new MockMultipartFile("file", "invoice.pdf", "application/pdf", "pdf".getBytes(StandardCharsets.UTF_8))
            );

            List<ClaimDocumentDto> refreshed = service.listDocuments(backend.claim.getId());
            assertThat(refreshed).hasSize(1);
            assertThat(refreshed.getFirst().fileName()).isEqualTo("invoice.pdf");
            assertThat(backend.listQueries.get()).isEqualTo(3);

            authenticateAs(backend.other);
            assertThat(service.listDocuments(backend.claim.getId())).hasSize(1);
            assertThat(backend.listQueries.get()).isEqualTo(4);
        }
    }

    private static void authenticateAs(UserAccount user) {
        AuthenticatedUser principal = new AuthenticatedUser(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                null
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of())
        );
    }

    @Configuration
    @Import({
            CacheConfig.class,
            OwnerScopedCacheEvictor.class,
            DocumentReadCacheService.class,
            ClaimDocumentService.class,
            ClaimDocumentMapper.class,
            CurrentUserProvider.class
    })
    static class DocCacheConfig {

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        DocumentStorageProperties documentStorageProperties() {
            return DocumentStorageProperties.localDefaults(tempDir.toString(), 10_485_760L);
        }

        @Bean
        DocumentStoragePort documentStoragePort(DocumentStorageProperties props) {
            return new LocalDocumentStorageAdapter(props);
        }

        @Bean
        InMemoryDocBackend backend() {
            return new InMemoryDocBackend();
        }

        @Bean
        ClaimRepository claimRepository(InMemoryDocBackend backend) {
            return backend.claimRepository();
        }

        @Bean
        ClaimDocumentRepository claimDocumentRepository(InMemoryDocBackend backend) {
            return backend.claimDocumentRepository();
        }

        @Bean
        UserAccountRepository userAccountRepository(InMemoryDocBackend backend) {
            return backend.userAccountRepository();
        }
    }

    static final class InMemoryDocBackend {
        final UserAccount owner = UserAccount.builder()
                .id(OWNER_ID)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();
        final UserAccount other = UserAccount.builder()
                .id(OTHER_ID)
                .name("Aarav Mehta")
                .email("admin@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.ADMIN)
                .build();
        final Claim claim = Claim.builder()
                .id(UUID.randomUUID())
                .ownerUser(owner)
                .status(ClaimStatus.SUBMITTED)
                .build();
        final Map<UUID, ClaimDocument> docs = new ConcurrentHashMap<>();
        final AtomicInteger listQueries = new AtomicInteger(0);

        private static <T> T proxy(Class<T> iface, java.lang.reflect.InvocationHandler handler) {
            return iface.cast(Proxy.newProxyInstance(
                    iface.getClassLoader(),
                    new Class<?>[]{iface},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                case "toString" -> "Stub" + iface.getSimpleName();
                                default -> null;
                            };
                        }
                        return handler.invoke(proxy, method, args);
                    }
            ));
        }

        ClaimRepository claimRepository() {
            return proxy(ClaimRepository.class, (proxy, method, args) -> {
                        if ("findWithDetailsById".equals(method.getName())) {
                            UUID cid = (UUID) args[0];
                            return claim.getId().equals(cid) ? Optional.of(claim) : Optional.empty();
                        }
                        if ("findByIdAndOwnerUserId".equals(method.getName())) {
                            UUID cid = (UUID) args[0];
                            UUID oid = (UUID) args[1];
                            if (claim.getId().equals(cid) && OWNER_ID.equals(oid)) {
                                return Optional.of(claim);
                            }
                            return Optional.empty();
                        }
                        throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                    }
            );
        }

        ClaimDocumentRepository claimDocumentRepository() {
            return proxy(ClaimDocumentRepository.class, (proxy, method, args) -> switch (method.getName()) {
                        case "findByClaimIdOrderByUploadedAtDesc" -> {
                            listQueries.incrementAndGet();
                            UUID cid = (UUID) args[0];
                            yield docs.values().stream()
                                    .filter(d -> Objects.equals(d.getClaim().getId(), cid))
                                    .sorted(Comparator.comparing(ClaimDocument::getUploadedAt).reversed())
                                    .toList();
                        }
                        case "findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc" -> {
                            listQueries.incrementAndGet();
                            UUID cid = (UUID) args[0];
                            UUID oid = (UUID) args[1];
                            yield docs.values().stream()
                                    .filter(d -> Objects.equals(d.getClaim().getId(), cid))
                                    .filter(d -> Objects.equals(d.getClaim().getOwnerUser().getId(), oid))
                                    .sorted(Comparator.comparing(ClaimDocument::getUploadedAt).reversed())
                                    .toList();
                        }
                        case "saveAndFlush" -> {
                            ClaimDocument entity = (ClaimDocument) args[0];
                            entity.setId(UUID.randomUUID());
                            entity.setUploadedAt(Instant.now());
                            docs.put(entity.getId(), entity);
                            yield entity;
                        }
                        default -> throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                    }
            );
        }

        UserAccountRepository userAccountRepository() {
            return proxy(UserAccountRepository.class, (proxy, method, args) -> {
                        if ("findById".equals(method.getName())) {
                            UUID uid = (UUID) args[0];
                            if (OWNER_ID.equals(uid)) return Optional.of(owner);
                            if (OTHER_ID.equals(uid)) return Optional.of(other);
                            return Optional.empty();
                        }
                        throw new UnsupportedOperationException("Unexpected call: " + method.getName());
                    }
            );
        }
    }
}
