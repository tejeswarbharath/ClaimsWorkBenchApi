package com.ceci.claimsworkbenchapi.workflow.service;

import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimCreatedDomainEvent;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import com.ceci.claimsworkbenchapi.workflow.entity.WorkflowRole;
import com.ceci.claimsworkbenchapi.workflow.repository.ClaimEventRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ClaimAuditListener {

    private final ClaimEventRepository claimEventRepository;
    private final ClaimRepository claimRepository;
    private final UserAccountRepository userAccountRepository;

    @EventListener
    public void onClaimCreated(ClaimCreatedDomainEvent event) {
        ClaimEvent initialEvent = ClaimEvent.builder()
                .claim(claimRepository.getReferenceById(event.claimId()))
                .fromStatus(null)
                .toStatus(ClaimStatus.SUBMITTED)
                .actorUser(userAccountRepository.getReferenceById(event.actorUserId()))
                .workflowRoleActed(WorkflowRole.SUBMITTER)
                .action("CLAIM_SUBMITTED")
                .comment(event.comment())
                .build();
        claimEventRepository.save(initialEvent);
    }
}
