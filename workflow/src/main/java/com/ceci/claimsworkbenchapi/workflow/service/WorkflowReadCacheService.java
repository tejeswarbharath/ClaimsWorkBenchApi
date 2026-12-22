package com.ceci.claimsworkbenchapi.workflow.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.cache.CacheNames;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimEventResponse;
import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import com.ceci.claimsworkbenchapi.workflow.mapper.ClaimWorkflowMapper;
import com.ceci.claimsworkbenchapi.workflow.repository.ClaimEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class WorkflowReadCacheService {

    private final ClaimRepository claimRepository;
    private final ClaimEventRepository claimEventRepository;
    private final ClaimWorkflowMapper claimWorkflowMapper;

    @Cacheable(
            cacheNames = CacheNames.WORKFLOW_EVENTS,
            key = "new com.ceci.claimsworkbenchapi.common.cache.OwnerClaimCacheKey(#currentUser.id(), #claimId)"
    )
    @Transactional(readOnly = true)
    public List<ClaimEventResponse> listClaimEvents(AuthenticatedUser currentUser, UUID claimId) {
        claimRepository.findWithDetailsByIdAndOwnerUserId(claimId, currentUser.id())
                .orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + claimId));

        List<ClaimEvent> events = claimEventRepository.findByClaimIdAndClaimOwnerUserIdOrderByCreatedAtAsc(
                claimId,
                currentUser.id()
        );
        return List.copyOf(claimWorkflowMapper.toEventList(events));
    }
}
