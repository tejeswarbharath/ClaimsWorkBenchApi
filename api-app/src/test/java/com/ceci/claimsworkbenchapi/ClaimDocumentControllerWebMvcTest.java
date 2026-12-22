package com.ceci.claimsworkbenchapi;

import com.ceci.claimsworkbenchapi.auth.config.SecurityConfig;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.auth.service.JwtService;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.ceci.claimsworkbenchapi.documents.controller.ClaimDocumentController;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.mapper.ClaimDocumentMapper;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import com.ceci.claimsworkbenchapi.documents.service.ClaimDocumentService;
import com.ceci.claimsworkbenchapi.documents.service.DocumentStoragePort;
import com.ceci.claimsworkbenchapi.documents.service.LocalDocumentStorageAdapter;
import com.ceci.claimsworkbenchapi.documents.service.StoredDocumentObject;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;
import org.springframework.test.context.support.DirtiesContextTestExecutionListener;
import org.springframework.test.context.web.ServletTestExecutionListener;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ClaimDocumentController.class)
@ActiveProfiles("test")
@Import({
        SecurityConfig.class,
        GlobalExceptionHandler.class,
        JwtService.class,
        CurrentUserProvider.class,
        ClaimDocumentMapper.class,
        ClaimDocumentService.class,
        ClaimDocumentControllerWebMvcTest.StubConfig.class
})
@TestExecutionListeners(
        listeners = {
                ServletTestExecutionListener.class,
                DependencyInjectionTestExecutionListener.class,
                DirtiesContextTestExecutionListener.class
        },
        mergeMode = TestExecutionListeners.MergeMode.REPLACE_DEFAULTS
)
class ClaimDocumentControllerWebMvcTest {

    private static final UUID ADMIN_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID CONTRIBUTOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @TempDir
    static Path tempStorageDir;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private InMemoryStore store;

    private String adminToken;
    private String contributorToken;
    private UUID contributorClaimId;
    private UUID adminClaimId;

    @BeforeEach
    void setUp() {
        store.reset();
        adminToken = jwtService.generateToken(store.users.get(ADMIN_ID));
        contributorToken = jwtService.generateToken(store.users.get(CONTRIBUTOR_ID));
        contributorClaimId = store.seedClaim(CONTRIBUTOR_ID);
        adminClaimId = store.seedClaim(ADMIN_ID);
    }

    @Test
    void unauthenticatedRequestsReturnConsistent401ApiError() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "police-report.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                "%PDF-1.4".getBytes(StandardCharsets.UTF_8)
        );

        mockMvc.perform(multipart("/api/claims/{claimId}/documents", contributorClaimId).file(file))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));

        mockMvc.perform(get("/api/claims/{claimId}/documents", contributorClaimId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));

        mockMvc.perform(get("/api/claims/{claimId}/documents/{docId}/download",
                        contributorClaimId, UUID.randomUUID()))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status", is(401)))
                .andExpect(jsonPath("$.code", is("UNAUTHORIZED")));
    }

    @Test
    void uploadsListsAndDownloadsDocumentForClaimOwner() throws Exception {
        byte[] content = "Police Report PDF Bytes".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "police report.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                content
        );

        MvcResult uploadResult = mockMvc.perform(
                        multipart("/api/claims/{claimId}/documents", contributorClaimId)
                                .file(file)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken)
                )
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, containsString("/download")))
                .andExpect(jsonPath("$.fileName", is("police_report.pdf")))
                .andExpect(jsonPath("$.contentType", is(MediaType.APPLICATION_PDF_VALUE)))
                .andExpect(jsonPath("$.storageUri", startsWith("gs://protectyou-claims-documents-test/claims/" + contributorClaimId + "/")))
                .andExpect(jsonPath("$.consoleUrl", startsWith("https://console.cloud.google.com/storage/browser/_details/protectyou-claims-documents-test/claims/" + contributorClaimId + "/")))
                .andReturn();

        String documentId = JsonPath.read(uploadResult.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/claims/{claimId}/documents", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id", is(documentId)))
                .andExpect(jsonPath("$[0].fileName", is("police_report.pdf")));

        mockMvc.perform(get("/api/claims/{claimId}/documents/{docId}/download", contributorClaimId, documentId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("police_report.pdf")))
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(content().bytes(content));

        mockMvc.perform(get("/api/claims/{claimId}/documents/{docId}/download", contributorClaimId, documentId)
                        .param("inline", "true")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("inline")))
                .andExpect(content().bytes(content));
    }

    @Test
    void enforcesCrossUserIsolation404AndValidation400() throws Exception {
        MockMultipartFile validFile = new MockMultipartFile(
                "file",
                "estimate.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                "estimate-pdf".getBytes(StandardCharsets.UTF_8)
        );

        // Admin CAN list, download, and upload on Contributor's claim
        mockMvc.perform(multipart("/api/claims/{claimId}/documents", contributorClaimId)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName", is("estimate.pdf")));

        mockMvc.perform(get("/api/claims/{claimId}/documents", contributorClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        // Admin uploads to Admin's claim; Contributor CAN list it, but gets 403 trying to upload to Admin's claim
        mockMvc.perform(multipart("/api/claims/{claimId}/documents", adminClaimId)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/claims/{claimId}/documents", adminClaimId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)));

        mockMvc.perform(multipart("/api/claims/{claimId}/documents", adminClaimId)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code", is("FORBIDDEN")));

        // Unknown claim -> 404
        mockMvc.perform(get("/api/claims/{claimId}/documents", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")));

        // Empty file -> 400
        MockMultipartFile emptyFile = new MockMultipartFile(
                "file",
                "empty.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                new byte[0]
        );
        mockMvc.perform(multipart("/api/claims/{claimId}/documents", contributorClaimId)
                        .file(emptyFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));

        // Disallowed file extension -> 400
        MockMultipartFile exeFile = new MockMultipartFile(
                "file",
                "malware.exe",
                MediaType.APPLICATION_OCTET_STREAM_VALUE,
                "MZ".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/claims/{claimId}/documents", contributorClaimId)
                        .file(exeFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));
    }

    @Test
    void returns503ServiceUnavailableWhenStorageFails() throws Exception {
        MockMultipartFile validFile = new MockMultipartFile(
                "file",
                "estimate.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                "estimate-pdf".getBytes(StandardCharsets.UTF_8)
        );
        store.failStorage.set(true);
        try {
            mockMvc.perform(multipart("/api/claims/{claimId}/documents", contributorClaimId)
                            .file(validFile)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + contributorToken))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.status", is(503)))
                    .andExpect(jsonPath("$.code", is("SERVICE_UNAVAILABLE")));
        } finally {
            store.failStorage.set(false);
        }
    }

    @TestConfiguration
    static class StubConfig {

        @Bean
        InMemoryStore inMemoryStore() {
            return new InMemoryStore();
        }

        @Bean
        DocumentStorageProperties documentStorageProperties() {
            return new DocumentStorageProperties(
                    DocumentStorageProperties.StorageMode.LOCAL,
                    tempStorageDir.toString(),
                    "protectyou-claims-documents-test",
                    "claims",
                    10_485_760L,
                    null,
                    null,
                    1_000L,
                    2_000L
            );
        }

        @Bean
        DocumentStoragePort documentStoragePort(DocumentStorageProperties properties, InMemoryStore store) {
            LocalDocumentStorageAdapter delegate = new LocalDocumentStorageAdapter(properties);
            return new DocumentStoragePort() {
                @Override
                public StoredDocumentObject store(
                        UUID claimId,
                        UUID objectId,
                        String sanitizedFileName,
                        String contentType,
                        byte[] content
                ) {
                    if (store.failStorage.get()) {
                        throw new IllegalStateException("Simulated storage outage");
                    }
                    return delegate.store(claimId, objectId, sanitizedFileName, contentType, content);
                }

                @Override
                public byte[] load(String storageUri) {
                    if (store.failStorage.get()) {
                        throw new IllegalStateException("Simulated storage outage");
                    }
                    return delegate.load(storageUri);
                }

                @Override
                public void delete(String storageUri) {
                    delegate.delete(storageUri);
                }
            };
        }

        @Bean
        UserAccountRepository userAccountRepository(InMemoryStore store) {
            return proxy(UserAccountRepository.class, (method, args) -> {
                if ("findById".equals(method.getName())) {
                    return Optional.ofNullable(store.users.get((UUID) args[0]));
                }
                if ("findByEmailIgnoreCase".equals(method.getName())) {
                    String email = (String) args[0];
                    return store.users.values().stream()
                            .filter(u -> u.getEmail().equalsIgnoreCase(email))
                            .findFirst();
                }
                return null;
            });
        }

        @Bean
        ClaimRepository claimRepository(InMemoryStore store) {
            return proxy(ClaimRepository.class, (method, args) -> {
                if ("findWithDetailsById".equals(method.getName())) {
                    return Optional.ofNullable(store.claims.get((UUID) args[0]));
                }
                if ("findByIdAndOwnerUserId".equals(method.getName())
                        || "findWithDetailsByIdAndOwnerUserId".equals(method.getName())) {
                    UUID claimId = (UUID) args[0];
                    UUID ownerId = (UUID) args[1];
                    Claim claim = store.claims.get(claimId);
                    if (claim != null && claim.getOwnerUser().getId().equals(ownerId)) {
                        return Optional.of(claim);
                    }
                    return Optional.empty();
                }
                return null;
            });
        }

        @Bean
        ClaimDocumentRepository claimDocumentRepository(InMemoryStore store) {
            return proxy(ClaimDocumentRepository.class, (method, args) -> {
                switch (method.getName()) {
                    case "save", "saveAndFlush" -> {
                        ClaimDocument doc = (ClaimDocument) args[0];
                        UUID id = doc.getId() != null ? doc.getId() : UUID.randomUUID();
                        ClaimDocument persisted = ClaimDocument.builder()
                                .id(id)
                                .claim(doc.getClaim())
                                .fileName(doc.getFileName())
                                .contentType(doc.getContentType())
                                .sizeBytes(doc.getSizeBytes())
                                .storageUri(doc.getStorageUri())
                                .consoleUrl(doc.getConsoleUrl())
                                .uploadedByUser(doc.getUploadedByUser())
                                .uploadedAt(doc.getUploadedAt() != null ? doc.getUploadedAt() : Instant.now())
                                .build();
                        store.documents.put(id, persisted);
                        return persisted;
                    }
                    case "findByClaimIdOrderByUploadedAtDesc" -> {
                        UUID claimId = (UUID) args[0];
                        return store.documents.values().stream()
                                .filter(d -> d.getClaim().getId().equals(claimId))
                                .sorted(Comparator.comparing(ClaimDocument::getUploadedAt).reversed())
                                .toList();
                    }
                    case "findByIdAndClaimId" -> {
                        UUID docId = (UUID) args[0];
                        UUID claimId = (UUID) args[1];
                        ClaimDocument doc = store.documents.get(docId);
                        if (doc != null && doc.getClaim().getId().equals(claimId)) {
                            return Optional.of(doc);
                        }
                        return Optional.empty();
                    }
                    case "findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc" -> {
                        UUID claimId = (UUID) args[0];
                        UUID ownerId = (UUID) args[1];
                        return store.documents.values().stream()
                                .filter(d -> d.getClaim().getId().equals(claimId)
                                        && d.getClaim().getOwnerUser().getId().equals(ownerId))
                                .sorted(Comparator.comparing(ClaimDocument::getUploadedAt).reversed())
                                .toList();
                    }
                    case "findByIdAndClaimIdAndClaimOwnerUserId" -> {
                        UUID docId = (UUID) args[0];
                        UUID claimId = (UUID) args[1];
                        UUID ownerId = (UUID) args[2];
                        ClaimDocument doc = store.documents.get(docId);
                        if (doc != null
                                && doc.getClaim().getId().equals(claimId)
                                && doc.getClaim().getOwnerUser().getId().equals(ownerId)) {
                            return Optional.of(doc);
                        }
                        return Optional.empty();
                    }
                    default -> throw new UnsupportedOperationException(
                            "Unexpected ClaimDocumentRepository call: " + method.getName()
                    );
                }
            });
        }

        @FunctionalInterface
        private interface MethodHandler {
            Object handle(java.lang.reflect.Method method, Object[] args);
        }

        @SuppressWarnings("unchecked")
        private static <T> T proxy(Class<T> iface, MethodHandler handler) {
            return (T) Proxy.newProxyInstance(
                    iface.getClassLoader(),
                    new Class<?>[]{iface},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() == Object.class) {
                            return switch (method.getName()) {
                                case "hashCode" -> System.identityHashCode(proxy);
                                case "equals" -> proxy == args[0];
                                case "toString" -> iface.getSimpleName() + "Proxy";
                                default -> null;
                            };
                        }
                        return handler.handle(method, args);
                    }
            );
        }
    }

    static final class InMemoryStore {
        final Map<UUID, UserAccount> users = new ConcurrentHashMap<>();
        final Map<UUID, Claim> claims = new ConcurrentHashMap<>();
        final Map<UUID, ClaimDocument> documents = new ConcurrentHashMap<>();
        final AtomicBoolean failStorage = new AtomicBoolean(false);

        void reset() {
            users.clear();
            claims.clear();
            documents.clear();
            failStorage.set(false);
            users.put(ADMIN_ID, UserAccount.builder()
                    .id(ADMIN_ID)
                    .name("Aarav Mehta")
                    .email("admin@protectyou.insure")
                    .passwordHash("$2a$10$dummy")
                    .role(UserRole.ADMIN)
                    .build());
            users.put(CONTRIBUTOR_ID, UserAccount.builder()
                    .id(CONTRIBUTOR_ID)
                    .name("Maya Lin")
                    .email("contributor@protectyou.insure")
                    .passwordHash("$2a$10$dummy")
                    .role(UserRole.CONTRIBUTOR)
                    .build());
        }

        UUID seedClaim(UUID ownerId) {
            UUID claimId = UUID.randomUUID();
            Claim claim = Claim.builder()
                    .id(claimId)
                    .ownerUser(users.get(ownerId))
                    .status(ClaimStatus.SUBMITTED)
                    .version(0L)
                    .build();
            claims.put(claimId, claim);
            return claimId;
        }
    }
}
