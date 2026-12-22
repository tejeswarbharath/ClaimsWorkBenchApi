package com.ceci.claimsworkbenchapi.documents.controller;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.exception.GlobalExceptionHandler;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.mapper.ClaimDocumentMapper;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import com.ceci.claimsworkbenchapi.documents.service.ClaimDocumentService;
import com.ceci.claimsworkbenchapi.documents.service.LocalDocumentStorageAdapter;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ClaimDocumentControllerTest {

    private static final UUID OWNER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @TempDir
    Path tempDir;

    private MockMvc mockMvc;
    private UUID claimId;
    private Map<UUID, ClaimDocument> docStore;

    @BeforeEach
    void setUp() {
        UserAccount owner = UserAccount.builder()
                .id(OWNER_ID)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();
        claimId = UUID.randomUUID();
        Claim claim = Claim.builder()
                .id(claimId)
                .ownerUser(owner)
                .status(ClaimStatus.SUBMITTED)
                .build();
        docStore = new LinkedHashMap<>();

        DocumentStorageProperties props = DocumentStorageProperties.localDefaults(
                tempDir.toString(),
                10_485_760L
        );

        ClaimDocumentService service = new ClaimDocumentService(
                stubClaimRepo(Map.of(claimId, claim)),
                stubDocumentRepo(),
                stubUserRepo(Map.of(OWNER_ID, owner)),
                new LocalDocumentStorageAdapter(props),
                props,
                new ClaimDocumentMapper(),
                new CurrentUserProvider()
        );

        mockMvc = MockMvcBuilders.standaloneSetup(new ClaimDocumentController(service))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        new AuthenticatedUser(OWNER_ID, owner.getName(), owner.getEmail(), owner.getRole(), null),
                        null,
                        List.of()
                )
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldUploadListAndDownloadDocumentThroughController() throws Exception {
        byte[] content = "surveyor-report".getBytes(StandardCharsets.UTF_8);
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "surveyor.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                content
        );

        MvcResult uploadResult = mockMvc.perform(multipart("/api/claims/{claimId}/documents", claimId).file(file))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.LOCATION, containsString("/documents/")))
                .andExpect(jsonPath("$.fileName", is("surveyor.pdf")))
                .andExpect(jsonPath("$.storageUri", containsString("gs://protectyou-claims-documents/claims/")))
                .andExpect(jsonPath("$.consoleUrl", containsString("https://console.cloud.google.com/")))
                .andReturn();

        String docId = JsonPath.read(uploadResult.getResponse().getContentAsString(), "$.id");

        mockMvc.perform(get("/api/claims/{claimId}/documents", claimId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id", is(docId)));

        mockMvc.perform(get("/api/claims/{claimId}/documents/{docId}/download", claimId, docId))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
                .andExpect(content().bytes(content));

        mockMvc.perform(get("/api/claims/{claimId}/documents/{docId}/download", claimId, docId)
                        .param("inline", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("inline")));
    }

    @Test
    void shouldReturn400And404ApiErrorsForInvalidUploadOrMissingDocument() throws Exception {
        MockMultipartFile badType = new MockMultipartFile(
                "file",
                "script.html",
                MediaType.TEXT_HTML_VALUE,
                "<script>".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/claims/{claimId}/documents", claimId).file(badType))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code", is("BUSINESS_VALIDATION_ERROR")));

        mockMvc.perform(get("/api/claims/{claimId}/documents/{docId}/download", claimId, UUID.randomUUID()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code", is("RESOURCE_NOT_FOUND")));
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
                        UUID id = (UUID) args[0];
                        UUID ownerId = (UUID) args[1];
                        return Optional.ofNullable(claims.get(id))
                                .filter(c -> Objects.equals(c.getOwnerUser().getId(), ownerId));
                    }
                    throw new UnsupportedOperationException("Unexpected method: " + method.getName());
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
                            UUID cId = (UUID) args[0];
                            yield docStore.values().stream()
                                    .filter(d -> Objects.equals(d.getClaim().getId(), cId))
                                    .toList();
                        }
                        case "findByIdAndClaimId" -> {
                            UUID docId = (UUID) args[0];
                            UUID cId = (UUID) args[1];
                            yield Optional.ofNullable(docStore.get(docId))
                                    .filter(d -> Objects.equals(d.getClaim().getId(), cId));
                        }
                        case "findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc" -> {
                            UUID cId = (UUID) args[0];
                            UUID ownerId = (UUID) args[1];
                            yield docStore.values().stream()
                                    .filter(d -> Objects.equals(d.getClaim().getId(), cId))
                                    .filter(d -> Objects.equals(d.getClaim().getOwnerUser().getId(), ownerId))
                                    .toList();
                        }
                        case "findByIdAndClaimIdAndClaimOwnerUserId" -> {
                            UUID docId = (UUID) args[0];
                            UUID cId = (UUID) args[1];
                            UUID ownerId = (UUID) args[2];
                            yield Optional.ofNullable(docStore.get(docId))
                                    .filter(d -> Objects.equals(d.getClaim().getId(), cId))
                                    .filter(d -> Objects.equals(d.getClaim().getOwnerUser().getId(), ownerId));
                        }
                        default -> throw new UnsupportedOperationException("Unexpected method: " + method.getName());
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
                    throw new UnsupportedOperationException("Unexpected method: " + method.getName());
                }
        );
    }
}
