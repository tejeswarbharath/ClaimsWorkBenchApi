package com.ceci.claimsworkbenchapi.workflow.dto;

import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.workflow.entity.WorkflowRole;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.util.Arrays;
import java.util.List;

@Getter
@RequiredArgsConstructor
public enum WorkflowActionType {

    SUBMIT_TO_DIRECTOR(
            ClaimStatus.SUBMITTED,
            ClaimStatus.PENDING_DIRECTOR_APPROVAL,
            WorkflowRole.ADJUSTER,
            "SUBMIT_TO_DIRECTOR",
            false,
            null,
            "Adjuster submitted claim for Director approval"
    ),
    DIRECTOR_APPROVE(
            ClaimStatus.PENDING_DIRECTOR_APPROVAL,
            ClaimStatus.PENDING_FINANCE_APPROVAL,
            WorkflowRole.DIRECTOR,
            "DIRECTOR_APPROVED",
            false,
            null,
            "Director approved claim for Finance approval"
    ),
    DIRECTOR_REJECT(
            ClaimStatus.PENDING_DIRECTOR_APPROVAL,
            ClaimStatus.DENIED,
            WorkflowRole.DIRECTOR,
            "DIRECTOR_REJECTED",
            true,
            "Director rejected the claim: ",
            null
    ),
    FINANCE_APPROVE(
            ClaimStatus.PENDING_FINANCE_APPROVAL,
            ClaimStatus.CUSTOMER_CLAIM_PENDING,
            WorkflowRole.FINANCE,
            "FINANCE_APPROVED",
            false,
            null,
            "Finance approved claim and dispatched repair partner"
    ),
    FINANCE_REJECT(
            ClaimStatus.PENDING_FINANCE_APPROVAL,
            ClaimStatus.DENIED,
            WorkflowRole.FINANCE,
            "FINANCE_REJECTED",
            true,
            "Finance rejected the claim: ",
            null
    ),
    MARK_COMPLETE(
            ClaimStatus.CUSTOMER_CLAIM_PENDING,
            ClaimStatus.CUSTOMER_CLAIM_SUCCESSFUL,
            WorkflowRole.PARTNER_REPAIRER,
            "CLAIM_MARKED_COMPLETE",
            false,
            null,
            "Claim repair and settlement marked complete"
    );

    private final ClaimStatus requiredFromStatus;
    private final ClaimStatus targetStatus;
    private final WorkflowRole workflowRoleActed;
    private final String auditAction;
    private final boolean commentRequired;
    private final String rejectionPrefix;
    private final String defaultAuditComment;

    public static List<WorkflowActionType> availableActionsFor(ClaimStatus status) {
        if (status == null) {
            return List.of();
        }
        return Arrays.stream(values())
                .filter(action -> action.requiredFromStatus == status)
                .toList();
    }
}
