package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.cache.OwnerScopedCacheEvictor;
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
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

@Slf4j
@Service
public class ClaimDocumentService {

    public static final String RESILIENCE_INSTANCE = "documentStorage";

    private static final int MAX_FILENAME_LENGTH = 255;

    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "application/pdf",
            "image/png",
            "image/jpeg",
            "image/webp",
            "text/plain",
            "text/csv",
            "application/msword",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    );

    private static final Map<String, String> EXTENSION_CONTENT_TYPES = Map.ofEntries(
            Map.entry("pdf", "application/pdf"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("webp", "image/webp"),
            Map.entry("txt", "text/plain"),
            Map.entry("csv", "text/csv"),
            Map.entry("doc", "application/msword"),
            Map.entry("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    );

    private final ClaimRepository claimRepository;
    private final ClaimDocumentRepository claimDocumentRepository;
    private final UserAccountRepository userAccountRepository;
    private final DocumentStoragePort documentStoragePort;
    private final DocumentStorageProperties properties;
    private final ClaimDocumentMapper claimDocumentMapper;
    private final CurrentUserProvider currentUserProvider;
    private final TransactionOperations writeTransactionOperations;
    private final TransactionOperations readTransactionOperations;
    private final CircuitBreaker storageCircuitBreaker;
    private final Bulkhead storageBulkhead;
    private final Counter storageFallbackCounter;
    private final DocumentReadCacheService documentReadCacheService;
    private final OwnerScopedCacheEvictor cacheEvictor;

    @Autowired
    public ClaimDocumentService(
            ClaimRepository claimRepository,
            ClaimDocumentRepository claimDocumentRepository,
            UserAccountRepository userAccountRepository,
            DocumentStoragePort documentStoragePort,
            DocumentStorageProperties properties,
            ClaimDocumentMapper claimDocumentMapper,
            CurrentUserProvider currentUserProvider,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider,
            ObjectProvider<CircuitBreakerRegistry> circuitBreakerRegistryProvider,
            ObjectProvider<BulkheadRegistry> bulkheadRegistryProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider,
            ObjectProvider<DocumentReadCacheService> documentReadCacheServiceProvider,
            ObjectProvider<OwnerScopedCacheEvictor> cacheEvictorProvider
    ) {
        this(
                claimRepository,
                claimDocumentRepository,
                userAccountRepository,
                documentStoragePort,
                properties,
                claimDocumentMapper,
                currentUserProvider,
                createWriteTx(transactionManagerProvider.getIfAvailable()),
                createReadTx(transactionManagerProvider.getIfAvailable()),
                circuitBreakerRegistryProvider.getIfAvailable(ClaimDocumentService::createDefaultCircuitBreakerRegistry),
                bulkheadRegistryProvider.getIfAvailable(BulkheadRegistry::ofDefaults),
                meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new),
                documentReadCacheServiceProvider.getIfAvailable(
                        () -> new DocumentReadCacheService(claimRepository, claimDocumentRepository, claimDocumentMapper)
                ),
                cacheEvictorProvider.getIfAvailable(
                        () -> new OwnerScopedCacheEvictor(null, meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new))
                )
        );
    }

    public ClaimDocumentService(
            ClaimRepository claimRepository,
            ClaimDocumentRepository claimDocumentRepository,
            UserAccountRepository userAccountRepository,
            DocumentStoragePort documentStoragePort,
            DocumentStorageProperties properties,
            ClaimDocumentMapper claimDocumentMapper,
            CurrentUserProvider currentUserProvider
    ) {
        this(
                claimRepository,
                claimDocumentRepository,
                userAccountRepository,
                documentStoragePort,
                properties,
                claimDocumentMapper,
                currentUserProvider,
                TransactionOperations.withoutTransaction(),
                TransactionOperations.withoutTransaction(),
                createDefaultCircuitBreakerRegistry(),
                BulkheadRegistry.ofDefaults(),
                new SimpleMeterRegistry()
        );
    }

    public ClaimDocumentService(
            ClaimRepository claimRepository,
            ClaimDocumentRepository claimDocumentRepository,
            UserAccountRepository userAccountRepository,
            DocumentStoragePort documentStoragePort,
            DocumentStorageProperties properties,
            ClaimDocumentMapper claimDocumentMapper,
            CurrentUserProvider currentUserProvider,
            TransactionOperations writeTransactionOperations,
            TransactionOperations readTransactionOperations
    ) {
        this(
                claimRepository,
                claimDocumentRepository,
                userAccountRepository,
                documentStoragePort,
                properties,
                claimDocumentMapper,
                currentUserProvider,
                writeTransactionOperations,
                readTransactionOperations,
                createDefaultCircuitBreakerRegistry(),
                BulkheadRegistry.ofDefaults(),
                new SimpleMeterRegistry()
        );
    }

    public ClaimDocumentService(
            ClaimRepository claimRepository,
            ClaimDocumentRepository claimDocumentRepository,
            UserAccountRepository userAccountRepository,
            DocumentStoragePort documentStoragePort,
            DocumentStorageProperties properties,
            ClaimDocumentMapper claimDocumentMapper,
            CurrentUserProvider currentUserProvider,
            TransactionOperations writeTransactionOperations,
            TransactionOperations readTransactionOperations,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            MeterRegistry meterRegistry
    ) {
        this(
                claimRepository,
                claimDocumentRepository,
                userAccountRepository,
                documentStoragePort,
                properties,
                claimDocumentMapper,
                currentUserProvider,
                writeTransactionOperations,
                readTransactionOperations,
                circuitBreakerRegistry,
                bulkheadRegistry,
                meterRegistry,
                new DocumentReadCacheService(claimRepository, claimDocumentRepository, claimDocumentMapper),
                new OwnerScopedCacheEvictor(null, meterRegistry)
        );
    }

    public ClaimDocumentService(
            ClaimRepository claimRepository,
            ClaimDocumentRepository claimDocumentRepository,
            UserAccountRepository userAccountRepository,
            DocumentStoragePort documentStoragePort,
            DocumentStorageProperties properties,
            ClaimDocumentMapper claimDocumentMapper,
            CurrentUserProvider currentUserProvider,
            TransactionOperations writeTransactionOperations,
            TransactionOperations readTransactionOperations,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            MeterRegistry meterRegistry,
            DocumentReadCacheService documentReadCacheService,
            OwnerScopedCacheEvictor cacheEvictor
    ) {
        this.claimRepository = Objects.requireNonNull(claimRepository);
        this.claimDocumentRepository = Objects.requireNonNull(claimDocumentRepository);
        this.userAccountRepository = Objects.requireNonNull(userAccountRepository);
        this.documentStoragePort = Objects.requireNonNull(documentStoragePort);
        this.properties = Objects.requireNonNull(properties);
        this.claimDocumentMapper = Objects.requireNonNull(claimDocumentMapper);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.writeTransactionOperations = Objects.requireNonNull(writeTransactionOperations);
        this.readTransactionOperations = Objects.requireNonNull(readTransactionOperations);
        CircuitBreakerRegistry cbRegistry = Objects.requireNonNull(circuitBreakerRegistry);
        BulkheadRegistry bhRegistry = Objects.requireNonNull(bulkheadRegistry);
        MeterRegistry registry = Objects.requireNonNull(meterRegistry);
        this.documentReadCacheService = Objects.requireNonNull(documentReadCacheService);
        this.cacheEvictor = Objects.requireNonNull(cacheEvictor);

        this.storageCircuitBreaker = cbRegistry.circuitBreaker(RESILIENCE_INSTANCE);
        this.storageBulkhead = bhRegistry.bulkhead(RESILIENCE_INSTANCE);
        this.storageFallbackCounter = Counter.builder("claims.documents.storage.fallback")
                .description("Number of document storage fallback or circuit/bulkhead rejections")
                .register(registry);
    }

    public ClaimDocumentDto uploadDocument(UUID claimId, MultipartFile file) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        if (file == null || file.isEmpty()) {
            throw new BusinessValidationException("Uploaded file must not be empty");
        }
        if (file.getSize() > properties.maxFileSizeBytes()) {
            throw new BusinessValidationException(
                    "Uploaded file exceeds maximum allowed size of " + properties.maxFileSizeBytes() + " bytes"
            );
        }

        String safeFileName = sanitizeFileName(file.getOriginalFilename());
        String resolvedContentType = resolveAllowedContentType(file.getContentType(), safeFileName);
        byte[] content = readBytes(file);

        // Short read-only transaction verifies claim existence and upload permission before external storage I/O
        readTransactionOperations.executeWithoutResult(status -> {
            Claim claim = requireUploadPermittedClaim(claimId, currentUser);
            requireUploader(currentUser.id());
        });

        // External storage I/O stays outside DB transactions and runs inside Bulkhead + CircuitBreaker
        StoredDocumentObject stored = executeStorageCall(
                "upload",
                () -> documentStoragePort.store(
                        claimId,
                        UUID.randomUUID(),
                        safeFileName,
                        resolvedContentType,
                        content
                )
        );

        ClaimDocumentDto result;
        try {
            result = Objects.requireNonNull(writeTransactionOperations.execute(status -> {
                Claim claim = requireUploadPermittedClaim(claimId, currentUser);
                UserAccount uploader = requireUploader(currentUser.id());

                ClaimDocument entity = ClaimDocument.builder()
                        .claim(claim)
                        .fileName(safeFileName)
                        .contentType(resolvedContentType)
                        .sizeBytes((long) content.length)
                        .storageUri(stored.storageUri())
                        .consoleUrl(stored.consoleUrl())
                        .uploadedByUser(uploader)
                        .build();

                ClaimDocument saved = claimDocumentRepository.saveAndFlush(entity);
                return claimDocumentMapper.toDto(saved);
            }));
        } catch (RuntimeException ex) {
            deleteQuietly(stored.storageUri());
            throw ex;
        }
        cacheEvictor.evictOnWorkbenchDocumentMutation(claimId);
        return result;
    }

    @Transactional(readOnly = true)
    public List<ClaimDocumentDto> listDocuments(UUID claimId) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return documentReadCacheService.listDocuments(currentUser, claimId);
    }

    public ClaimDocumentDownload downloadDocument(UUID claimId, UUID documentId) {
        currentUserProvider.getCurrentUser();
        ClaimDocumentDto metadata = Objects.requireNonNull(readTransactionOperations.execute(status -> {
            ClaimDocument document = claimDocumentRepository
                    .findByIdAndClaimId(documentId, claimId)
                    .orElseThrow(() -> new ResourceNotFoundException("Claim document not found: " + documentId));
            return claimDocumentMapper.toDto(document);
        }));

        // External storage download runs outside DB transactions inside Bulkhead + CircuitBreaker
        byte[] content = loadProtectedBytes(metadata.storageUri());
        return new ClaimDocumentDownload(metadata, content);
    }

    /**
     * Loads stored document bytes inside the Resilience4j documentStorage Bulkhead + CircuitBreaker.
     */
    public byte[] loadProtectedBytes(String storageUri) {
        return executeStorageCall("download", () -> documentStoragePort.load(storageUri));
    }

    private <T> T executeStorageCall(String operation, Supplier<T> action) {
        Supplier<T> decorated = Bulkhead.decorateSupplier(
                storageBulkhead,
                CircuitBreaker.decorateSupplier(storageCircuitBreaker, action)
        );
        try {
            return decorated.get();
        } catch (ResourceNotFoundException | BusinessValidationException | UnauthorizedException expectedError) {
            throw expectedError;
        } catch (CallNotPermittedException ex) {
            storageFallbackCounter.increment();
            log.warn("[Storage Fallback] CircuitBreaker '{}' is OPEN during {}",
                    storageCircuitBreaker.getName(), operation);
            throw new ServiceUnavailableException(
                    "Document storage service is temporarily unavailable; please retry shortly",
                    ex
            );
        } catch (BulkheadFullException ex) {
            storageFallbackCounter.increment();
            log.warn("[Storage Fallback] Bulkhead '{}' is FULL during {}",
                    storageBulkhead.getName(), operation);
            throw new ServiceUnavailableException(
                    "Document storage capacity limit reached; please retry shortly",
                    ex
            );
        } catch (RuntimeException ex) {
            storageFallbackCounter.increment();
            log.error("[Storage Fallback] Storage {} failed; returning 503 Service Unavailable", operation, ex);
            throw new ServiceUnavailableException(
                    "Document storage service failed during " + operation + "; please retry shortly",
                    ex
            );
        }
    }

    private static CircuitBreakerRegistry createDefaultCircuitBreakerRegistry() {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                .ignoreExceptions(
                        ResourceNotFoundException.class,
                        BusinessValidationException.class,
                        UnauthorizedException.class
                )
                .build();
        return CircuitBreakerRegistry.of(config);
    }

    private Claim requireUploadPermittedClaim(UUID claimId, AuthenticatedUser currentUser) {
        Claim claim = claimRepository.findWithDetailsById(claimId)
                .orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + claimId));
        if (currentUser.role() != UserRole.ADMIN) {
            UUID ownerId = claim.getOwnerUser() != null ? claim.getOwnerUser().getId() : null;
            if (!Objects.equals(ownerId, currentUser.id())) {
                throw new ForbiddenOperationException(
                        "Contributors can only upload supporting documents to their own claims"
                );
            }
        }
        return claim;
    }

    private UserAccount requireUploader(UUID userId) {
        return userAccountRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("Authenticated user account no longer exists"));
    }

    private void deleteQuietly(String storageUri) {
        try {
            documentStoragePort.delete(storageUri);
        } catch (RuntimeException cleanupEx) {
            log.warn("Compensating document cleanup failed for storageUri={}", storageUri, cleanupEx);
        }
    }

    private static TransactionOperations createWriteTx(PlatformTransactionManager transactionManager) {
        return transactionManager == null
                ? TransactionOperations.withoutTransaction()
                : new TransactionTemplate(transactionManager);
    }

    private static TransactionOperations createReadTx(PlatformTransactionManager transactionManager) {
        if (transactionManager == null) {
            return TransactionOperations.withoutTransaction();
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        return template;
    }

    private static byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException ex) {
            throw new UncheckedIOException("Failed to read uploaded file content", ex);
        }
    }

    private static String sanitizeFileName(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            throw new BusinessValidationException("Uploaded file name is required");
        }
        String normalized = rawName.replace('\\', '/');
        int lastSlash = normalized.lastIndexOf('/');
        String baseName = lastSlash >= 0 ? normalized.substring(lastSlash + 1) : normalized;
        String cleaned = baseName.replaceAll("[^a-zA-Z0-9._-]", "_").trim();
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            throw new BusinessValidationException("Invalid uploaded file name");
        }
        if (cleaned.length() > MAX_FILENAME_LENGTH) {
            cleaned = cleaned.substring(cleaned.length() - MAX_FILENAME_LENGTH);
        }
        return cleaned;
    }

    private static String resolveAllowedContentType(String rawContentType, String fileName) {
        String normalized = rawContentType == null
                ? ""
                : rawContentType.split(";")[0].trim().toLowerCase(Locale.ROOT);

        if (ALLOWED_CONTENT_TYPES.contains(normalized)) {
            return normalized;
        }
        if (normalized.isEmpty() || "application/octet-stream".equals(normalized)) {
            int dotIndex = fileName.lastIndexOf('.');
            if (dotIndex > 0 && dotIndex < fileName.length() - 1) {
                String ext = fileName.substring(dotIndex + 1).toLowerCase(Locale.ROOT);
                String mapped = EXTENSION_CONTENT_TYPES.get(ext);
                if (mapped != null) {
                    return mapped;
                }
            }
        }
        throw new BusinessValidationException("Unsupported document content type: " + rawContentType);
    }
}
