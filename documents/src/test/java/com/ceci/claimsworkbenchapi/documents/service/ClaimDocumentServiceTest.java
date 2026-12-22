package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;
import com.ceci.claimsworkbenchapi.common.exception.ForbiddenOperationException;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.common.exception.ServiceUnavailableException;
import com.ceci.claimsworkbenchapi.common.exception.UnauthorizedException;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.ceci.claimsworkbenchapi.documents.dto.ClaimDocumentDownload;
import com.ceci.claimsworkbenchapi.documents.dto.ClaimDocumentDto;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.mapper.ClaimDocumentMapper;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimDocumentServiceTest {

    private static final UUID OWNER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID OTHER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @TempDir
    Path tempDir;

    private Claim ownedClaim;
    private Claim adminClaim;
    private Map<UUID, Claim> claimStore;
    private Map<UUID, ClaimDocument> docStore;
    private ClaimDocumentService service;

    @BeforeEach
    void setUp() {
        UserAccount owner = UserAccount.builder()
                .id(OWNER_ID)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();
        UserAccount adminUser = UserAccount.builder()
                .id(OTHER_ID)
                .name("Aarav Mehta")
                .email("admin@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.ADMIN)
                .build();
        ownedClaim = Claim.builder()
                .id(UUID.randomUUID())
                .ownerUser(owner)
                .status(ClaimStatus.SUBMITTED)
                .build();
        adminClaim = Claim.builder()
                .id(UUID.randomUUID())
                .ownerUser(adminUser)
                .status(ClaimStatus.SUBMITTED)
                .build();
        claimStore = new LinkedHashMap<>();
        claimStore.put(ownedClaim.getId(), ownedClaim);
        claimStore.put(adminClaim.getId(), adminClaim);
        docStore = new LinkedHashMap<>();

        DocumentStorageProperties props = DocumentStorageProperties.localDefaults(
                tempDir.toString(),
                1024L
        );

        service = new ClaimDocumentService(
                stubClaimRepo(claimStore),
                stubDocumentRepo(),
                stubUserRepo(Map.of(OWNER_ID, owner, OTHER_ID, adminUser)),
                new LocalDocumentStorageAdapter(props),
                props,
                new ClaimDocumentMapper(),
                new CurrentUserProvider()
        );

        authenticateAs(OWNER_ID, "Maya Lin", "contributor@protectyou.insure", UserRole.CONTRIBUTOR);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldUploadListAndDownloadDocumentWithSanitizedFileName() {
        byte[] content = "claim-evidence-pdf".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "../../folder/police report.pdf",
                "application/octet-stream",
                content
        );

        ClaimDocumentDto uploaded = service.uploadDocument(ownedClaim.getId(), file);

        assertThat(uploaded.id()).isNotNull();
        assertThat(uploaded.claimId()).isEqualTo(ownedClaim.getId());
        assertThat(uploaded.fileName()).isEqualTo("police_report.pdf");
        assertThat(uploaded.contentType()).isEqualTo("application/pdf");
        assertThat(uploaded.sizeBytes()).isEqualTo(content.length);
        assertThat(uploaded.storageUri()).startsWith("gs://protectyou-claims-documents/claims/");
        assertThat(uploaded.consoleUrl()).startsWith("https://console.cloud.google.com/storage/browser/_details/");
        assertThat(uploaded.uploadedByUserId()).isEqualTo(OWNER_ID);
        assertThat(uploaded.uploadedByName()).isEqualTo("Maya Lin");

        List<ClaimDocumentDto> listed = service.listDocuments(ownedClaim.getId());
        assertThat(listed).hasSize(1);
        assertThat(listed.getFirst().id()).isEqualTo(uploaded.id());

        ClaimDocumentDownload download = service.downloadDocument(ownedClaim.getId(), uploaded.id());
        assertThat(download.content()).isEqualTo(content);
        assertThat(download.metadata().fileName()).isEqualTo("police_report.pdf");
    }

    @Test
    void shouldRejectEmptyOversizedOrUnsupportedDocuments() {
        MockMultipartFile empty = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);
        assertThatThrownBy(() -> service.uploadDocument(ownedClaim.getId(), empty))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("empty");

        MockMultipartFile oversized = new MockMultipartFile(
                "file",
                "huge.pdf",
                "application/pdf",
                new byte[2048]
        );
        assertThatThrownBy(() -> service.uploadDocument(ownedClaim.getId(), oversized))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("maximum allowed size");

        MockMultipartFile executable = new MockMultipartFile(
                "file",
                "payload.exe",
                "application/x-msdownload",
                "MZ".getBytes(StandardCharsets.UTF_8)
        );
        assertThatThrownBy(() -> service.uploadDocument(ownedClaim.getId(), executable))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Unsupported document content type");
    }

    @Test
    void shouldAllowMutualReadAndAdminUploadsWhileRestrictingContributorUploadsOnAdminClaims() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "estimate.pdf",
                "application/pdf",
                "estimate".getBytes(StandardCharsets.UTF_8)
        );
        ClaimDocumentDto uploaded = service.uploadDocument(ownedClaim.getId(), file);

        // Admin can list, download, and upload on Contributor claims
        authenticateAs(OTHER_ID, "Aarav Mehta", "admin@protectyou.insure", UserRole.ADMIN);
        assertThat(service.listDocuments(ownedClaim.getId())).hasSize(1);
        assertThat(service.downloadDocument(ownedClaim.getId(), uploaded.id()).content()).isNotEmpty();

        ClaimDocumentDto adminDocOnAdminClaim = service.uploadDocument(adminClaim.getId(), file);
        ClaimDocumentDto adminDocOnContributorClaim = service.uploadDocument(ownedClaim.getId(), file);
        assertThat(adminDocOnContributorClaim.uploadedByUserId()).isEqualTo(OTHER_ID);

        // Contributor can view & download Admin claim documents, but gets 403 trying to upload on Admin claims
        authenticateAs(OWNER_ID, "Maya Lin", "contributor@protectyou.insure", UserRole.CONTRIBUTOR);
        assertThat(service.listDocuments(adminClaim.getId())).hasSize(1);
        assertThat(service.downloadDocument(adminClaim.getId(), adminDocOnAdminClaim.id()).content()).isNotEmpty();
        assertThatThrownBy(() -> service.uploadDocument(adminClaim.getId(), file))
                .isInstanceOf(ForbiddenOperationException.class);

        assertThatThrownBy(() -> service.listDocuments(UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void executesStorageIoOutsideTransactionsAndCompensatesOnDbSaveFailure() {
        List<String> events = new ArrayList<>();
        AtomicBoolean activeTransaction = new AtomicBoolean(false);
        AtomicBoolean failSave = new AtomicBoolean(false);
        List<String> deletedUris = new ArrayList<>();

        DocumentStorageProperties props = DocumentStorageProperties.localDefaults(
                tempDir.toString(),
                1024L
        );

        TransactionOperations readTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                events.add("read-tx:start");
                activeTransaction.set(true);
                try {
                    return action.doInTransaction(new SimpleTransactionStatus());
                } finally {
                    activeTransaction.set(false);
                    events.add("read-tx:end");
                }
            }
        };

        TransactionOperations writeTx = new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                events.add("write-tx:start");
                activeTransaction.set(true);
                try {
                    return action.doInTransaction(new SimpleTransactionStatus());
                } finally {
                    activeTransaction.set(false);
                    events.add("write-tx:end");
                }
            }
        };

        DocumentStoragePort storageSpy = new DocumentStoragePort() {
            private final LocalDocumentStorageAdapter delegate = new LocalDocumentStorageAdapter(props);

            @Override
            public StoredDocumentObject store(
                    UUID claimId,
                    UUID objectId,
                    String sanitizedFileName,
                    String contentType,
                    byte[] content
            ) {
                assertThat(activeTransaction.get()).isFalse();
                events.add("storage:store");
                return delegate.store(claimId, objectId, sanitizedFileName, contentType, content);
            }

            @Override
            public byte[] load(String storageUri) {
                assertThat(activeTransaction.get()).isFalse();
                events.add("storage:load");
                return delegate.load(storageUri);
            }

            @Override
            public void delete(String storageUri) {
                assertThat(activeTransaction.get()).isFalse();
                deletedUris.add(storageUri);
                delegate.delete(storageUri);
            }
        };

        UserAccount owner = ownedClaim.getOwnerUser();
        ClaimDocumentRepository failingRepo = (ClaimDocumentRepository) Proxy.newProxyInstance(
                ClaimDocumentRepository.class.getClassLoader(),
                new Class<?>[]{ClaimDocumentRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "saveAndFlush" -> {
                        if (failSave.get()) {
                            throw new IllegalStateException("Simulated DB failure");
                        }
                        ClaimDocument doc = (ClaimDocument) args[0];
                        doc.setId(UUID.randomUUID());
                        doc.setUploadedAt(Instant.now());
                        docStore.put(doc.getId(), doc);
                        yield doc;
                    }
                    case "findByIdAndClaimId", "findByIdAndClaimIdAndClaimOwnerUserId" ->
                            Optional.ofNullable(docStore.get((UUID) args[0]));
                    default -> throw new UnsupportedOperationException("Unexpected method: " + method.getName());
                }
        );

        ClaimDocumentService decoupledService = new ClaimDocumentService(
                stubClaimRepo(Map.of(ownedClaim.getId(), ownedClaim)),
                failingRepo,
                stubUserRepo(Map.of(OWNER_ID, owner)),
                storageSpy,
                props,
                new ClaimDocumentMapper(),
                new CurrentUserProvider(),
                writeTx,
                readTx
        );

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "report.pdf",
                "application/pdf",
                "pdf-bytes".getBytes(StandardCharsets.UTF_8)
        );
        ClaimDocumentDto uploaded = decoupledService.uploadDocument(ownedClaim.getId(), file);
        assertThat(events).containsExactly(
                "read-tx:start", "read-tx:end",
                "storage:store",
                "write-tx:start", "write-tx:end"
        );

        events.clear();
        decoupledService.downloadDocument(ownedClaim.getId(), uploaded.id());
        assertThat(events).containsExactly(
                "read-tx:start", "read-tx:end",
                "storage:load"
        );

        failSave.set(true);
        assertThatThrownBy(() -> decoupledService.uploadDocument(ownedClaim.getId(), file))
                .isInstanceOf(IllegalStateException.class);
        assertThat(deletedUris).hasSize(1);
    }

    @Test
    void tripsStorageCircuitBreakerOpenAndReturns503WhileIgnoring404() {
        AtomicInteger storeAttempts = new AtomicInteger(0);
        AtomicInteger loadAttempts = new AtomicInteger(0);
        UserAccount owner = ownedClaim.getOwnerUser();
        DocumentStorageProperties props = DocumentStorageProperties.localDefaults(tempDir.toString(), 1024L);

        DocumentStoragePort failingStorage = new DocumentStoragePort() {
            @Override
            public StoredDocumentObject store(
                    UUID claimId,
                    UUID objectId,
                    String sanitizedFileName,
                    String contentType,
                    byte[] content
            ) {
                storeAttempts.incrementAndGet();
                throw new IllegalStateException("GCS backend timeout");
            }

            @Override
            public byte[] load(String storageUri) {
                loadAttempts.incrementAndGet();
                throw new ResourceNotFoundException("Object missing");
            }

            @Override
            public void delete(String storageUri) {
            }
        };

        ClaimDocument missingDoc = ClaimDocument.builder()
                .id(UUID.randomUUID())
                .claim(ownedClaim)
                .fileName("missing.pdf")
                .contentType("application/pdf")
                .sizeBytes(10L)
                .storageUri("gs://protectyou-claims-documents/claims/missing.pdf")
                .consoleUrl("https://console.cloud.google.com/storage/browser/_details/protectyou-claims-documents/claims/missing.pdf")
                .uploadedByUser(owner)
                .uploadedAt(Instant.now())
                .build();
        docStore.put(missingDoc.getId(), missingDoc);

        CircuitBreakerRegistry cbRegistry = CircuitBreakerRegistry.of(
                CircuitBreakerConfig.custom()
                        .slidingWindowSize(3)
                        .minimumNumberOfCalls(3)
                        .failureRateThreshold(50.0f)
                        .waitDurationInOpenState(Duration.ofSeconds(30))
                        .ignoreExceptions(
                                ResourceNotFoundException.class,
                                BusinessValidationException.class,
                                UnauthorizedException.class
                        )
                        .build()
        );
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();

        ClaimDocumentService resilientService = new ClaimDocumentService(
                stubClaimRepo(Map.of(ownedClaim.getId(), ownedClaim)),
                stubDocumentRepo(),
                stubUserRepo(Map.of(OWNER_ID, owner)),
                failingStorage,
                props,
                new ClaimDocumentMapper(),
                new CurrentUserProvider(),
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                cbRegistry,
                BulkheadRegistry.ofDefaults(),
                metrics
        );

        // Ignored 404 misses must preserve 404 and never trip the circuit breaker
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> resilientService.downloadDocument(ownedClaim.getId(), missingDoc.getId()))
                    .isInstanceOf(ResourceNotFoundException.class);
        }
        assertThat(loadAttempts.get()).isEqualTo(4);
        CircuitBreaker cb = cbRegistry.circuitBreaker(ClaimDocumentService.RESILIENCE_INSTANCE);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "claim.pdf",
                "application/pdf",
                "bytes".getBytes(StandardCharsets.UTF_8)
        );

        // 3 consecutive storage failures trip the circuit open, converting to 503 ServiceUnavailableException
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> resilientService.uploadDocument(ownedClaim.getId(), file))
                    .isInstanceOf(ServiceUnavailableException.class);
        }
        assertThat(storeAttempts.get()).isEqualTo(3);
        assertThat(cb.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // 4th attempt short-circuits without touching DocumentStoragePort
        assertThatThrownBy(() -> resilientService.uploadDocument(ownedClaim.getId(), file))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessageContaining("temporarily unavailable")
                .hasCauseInstanceOf(CallNotPermittedException.class);
        assertThat(storeAttempts.get()).isEqualTo(3);
        assertThat(metrics.get("claims.documents.storage.fallback").counter().count()).isEqualTo(4.0d);
    }

    @Test
    void enforcesStorageBulkheadConcurrencyLimitReturning503InsteadOfHanging() throws Exception {
        UserAccount owner = ownedClaim.getOwnerUser();
        DocumentStorageProperties props = DocumentStorageProperties.localDefaults(tempDir.toString(), 1024L);
        CountDownLatch inFlightStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        LocalDocumentStorageAdapter localAdapter = new LocalDocumentStorageAdapter(props);

        DocumentStoragePort slowStorage = new DocumentStoragePort() {
            @Override
            public StoredDocumentObject store(
                    UUID claimId,
                    UUID objectId,
                    String sanitizedFileName,
                    String contentType,
                    byte[] content
            ) {
                inFlightStarted.countDown();
                try {
                    assertThat(releaseFirst.await(5, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return localAdapter.store(claimId, objectId, sanitizedFileName, contentType, content);
            }

            @Override
            public byte[] load(String storageUri) {
                return localAdapter.load(storageUri);
            }

            @Override
            public void delete(String storageUri) {
                localAdapter.delete(storageUri);
            }
        };

        BulkheadRegistry bulkheadRegistry = BulkheadRegistry.of(
                BulkheadConfig.custom()
                        .maxConcurrentCalls(1)
                        .maxWaitDuration(Duration.ZERO)
                        .build()
        );
        SimpleMeterRegistry metrics = new SimpleMeterRegistry();

        ClaimDocumentService boundedService = new ClaimDocumentService(
                stubClaimRepo(Map.of(ownedClaim.getId(), ownedClaim)),
                stubDocumentRepo(),
                stubUserRepo(Map.of(OWNER_ID, owner)),
                slowStorage,
                props,
                new ClaimDocumentMapper(),
                new CurrentUserProvider(),
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                CircuitBreakerRegistry.ofDefaults(),
                bulkheadRegistry,
                metrics
        );

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "claim.pdf",
                "application/pdf",
                "bytes".getBytes(StandardCharsets.UTF_8)
        );

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ClaimDocumentDto> firstCall = pool.submit(() -> {
                authenticateAs(OWNER_ID, "Maya Lin", "contributor@protectyou.insure", UserRole.CONTRIBUTOR);
                try {
                    return boundedService.uploadDocument(ownedClaim.getId(), file);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });

            assertThat(inFlightStarted.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> boundedService.uploadDocument(ownedClaim.getId(), file))
                    .isInstanceOf(ServiceUnavailableException.class)
                    .hasMessageContaining("capacity limit reached")
                    .hasCauseInstanceOf(BulkheadFullException.class);

            assertThat(metrics.get("claims.documents.storage.fallback").counter().count()).isEqualTo(1.0d);
            releaseFirst.countDown();
            assertThat(firstCall.get(5, TimeUnit.SECONDS).fileName()).isEqualTo("claim.pdf");
        } finally {
            releaseFirst.countDown();
            pool.shutdownNow();
        }
    }

    private static void authenticateAs(UUID id, String name, String email, UserRole role) {
        AuthenticatedUser principal = new AuthenticatedUser(id, name, email, role, null);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of())
        );
    }

    private static ClaimRepository stubClaimRepo(Map<UUID, Claim> claims) {
        return (ClaimRepository) Proxy.newProxyInstance(
                ClaimRepository.class.getClassLoader(),
                new Class<?>[]{ClaimRepository.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            case "toString" -> "StubClaimRepository";
                            default -> null;
                        };
                    }
                    if ("findWithDetailsById".equals(method.getName())) {
                        return Optional.ofNullable(claims.get((UUID) args[0]));
                    }
                    if ("findByIdAndOwnerUserId".equals(method.getName())) {
                        UUID claimId = (UUID) args[0];
                        UUID ownerId = (UUID) args[1];
                        return Optional.ofNullable(claims.get(claimId))
                                .filter(c -> Objects.equals(c.getOwnerUser().getId(), ownerId));
                    }
                    throw new UnsupportedOperationException("Unexpected ClaimRepository call: " + method.getName());
                }
        );
    }

    private ClaimDocumentRepository stubDocumentRepo() {
        return (ClaimDocumentRepository) Proxy.newProxyInstance(
                ClaimDocumentRepository.class.getClassLoader(),
                new Class<?>[]{ClaimDocumentRepository.class},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            case "toString" -> "StubClaimDocumentRepository";
                            default -> null;
                        };
                    }
                    return switch (method.getName()) {
                        case "saveAndFlush" -> {
                            ClaimDocument doc = (ClaimDocument) args[0];
                            if (doc.getId() == null) {
                                doc.setId(UUID.randomUUID());
                            }
                            if (doc.getUploadedAt() == null) {
                                doc.setUploadedAt(Instant.now());
                            }
                            docStore.put(doc.getId(), doc);
                            yield doc;
                        }
                        case "findByClaimIdOrderByUploadedAtDesc" -> {
                            UUID claimId = (UUID) args[0];
                            yield docStore.values().stream()
                                    .filter(d -> Objects.equals(d.getClaim().getId(), claimId))
                                    .sorted(Comparator.comparing(ClaimDocument::getUploadedAt).reversed())
                                    .toList();
                        }
                        case "findByIdAndClaimId" -> {
                            UUID docId = (UUID) args[0];
                            UUID claimId = (UUID) args[1];
                            yield Optional.ofNullable(docStore.get(docId))
                                    .filter(d -> Objects.equals(d.getClaim().getId(), claimId));
                        }
                        case "findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc" -> {
                            UUID claimId = (UUID) args[0];
                            UUID ownerId = (UUID) args[1];
                            yield docStore.values().stream()
                                    .filter(d -> Objects.equals(d.getClaim().getId(), claimId))
                                    .filter(d -> Objects.equals(d.getClaim().getOwnerUser().getId(), ownerId))
                                    .sorted(Comparator.comparing(ClaimDocument::getUploadedAt).reversed())
                                    .toList();
                        }
                        case "findByIdAndClaimIdAndClaimOwnerUserId" -> {
                            UUID docId = (UUID) args[0];
                            UUID claimId = (UUID) args[1];
                            UUID ownerId = (UUID) args[2];
                            yield Optional.ofNullable(docStore.get(docId))
                                    .filter(d -> Objects.equals(d.getClaim().getId(), claimId))
                                    .filter(d -> Objects.equals(d.getClaim().getOwnerUser().getId(), ownerId));
                        }
                        default -> throw new UnsupportedOperationException(
                                "Unexpected ClaimDocumentRepository call: " + method.getName()
                        );
                    };
                }
        );
    }

    private static UserAccountRepository stubUserRepo(Map<UUID, UserAccount> users) {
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
                    if ("findById".equals(method.getName())) {
                        return Optional.ofNullable(users.get((UUID) args[0]));
                    }
                    throw new UnsupportedOperationException("Unexpected UserAccountRepository call: " + method.getName());
                }
        );
    }
}
