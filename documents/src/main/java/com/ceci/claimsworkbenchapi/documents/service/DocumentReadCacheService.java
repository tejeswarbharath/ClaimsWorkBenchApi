package com.ceci.claimsworkbenchapi.documents.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.cache.CacheNames;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.documents.dto.ClaimDocumentDto;
import com.ceci.claimsworkbenchapi.documents.mapper.ClaimDocumentMapper;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DocumentReadCacheService {

    private final ClaimRepository claimRepository;
    private final ClaimDocumentRepository claimDocumentRepository;
    private final ClaimDocumentMapper claimDocumentMapper;

    @Cacheable(
            cacheNames = CacheNames.DOCUMENTS_LIST,
            key = "new com.ceci.claimsworkbenchapi.common.cache.OwnerClaimCacheKey(#currentUser.id(), #claimId)"
    )
    @Transactional(readOnly = true)
    public List<ClaimDocumentDto> listDocuments(AuthenticatedUser currentUser, UUID claimId) {
        claimRepository.findByIdAndOwnerUserId(claimId, currentUser.id())
                .orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + claimId));

        return claimDocumentRepository
                .findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc(claimId, currentUser.id())
                .stream()
                .map(claimDocumentMapper::toDto)
                .toList();
    }
}
