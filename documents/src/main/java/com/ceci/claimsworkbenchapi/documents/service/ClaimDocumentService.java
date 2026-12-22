package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.common.exception.UnauthorizedException;
import com.ceci.claimsworkbenchapi.documents.config.DocumentStorageProperties;
import com.ceci.claimsworkbenchapi.documents.dto.ClaimDocumentDownload;
import com.ceci.claimsworkbenchapi.documents.dto.ClaimDocumentDto;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.mapper.ClaimDocumentMapper;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ClaimDocumentService {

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

    @Transactional
    public ClaimDocumentDto uploadDocument(UUID claimId, MultipartFile file) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        Claim claim = requireOwnedClaim(claimId, currentUser.id());
        UserAccount uploader = userAccountRepository.findById(currentUser.id())
                .orElseThrow(() -> new UnauthorizedException("Authenticated user account no longer exists"));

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

        StoredDocumentObject stored = documentStoragePort.store(
                claim.getId(),
                UUID.randomUUID(),
                safeFileName,
                resolvedContentType,
                content
        );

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
    }

    @Transactional(readOnly = true)
    public List<ClaimDocumentDto> listDocuments(UUID claimId) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        requireOwnedClaim(claimId, currentUser.id());

        return claimDocumentRepository
                .findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc(claimId, currentUser.id())
                .stream()
                .map(claimDocumentMapper::toDto)
                .toList();
    }

    @Transactional(readOnly = true)
    public ClaimDocumentDownload downloadDocument(UUID claimId, UUID documentId) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        ClaimDocument document = claimDocumentRepository
                .findByIdAndClaimIdAndClaimOwnerUserId(documentId, claimId, currentUser.id())
                .orElseThrow(() -> new ResourceNotFoundException("Claim document not found: " + documentId));

        byte[] content = documentStoragePort.load(document.getStorageUri());
        return new ClaimDocumentDownload(claimDocumentMapper.toDto(document), content);
    }

    private Claim requireOwnedClaim(UUID claimId, UUID ownerUserId) {
        return claimRepository.findByIdAndOwnerUserId(claimId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + claimId));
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
