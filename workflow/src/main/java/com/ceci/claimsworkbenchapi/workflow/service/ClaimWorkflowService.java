package com.ceci.claimsworkbenchapi.workflow.service;

import com.ceci.claimsworkbenchapi.auth.dto.AuthenticatedUser;
import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.auth.service.CurrentUserProvider;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimDetailResponse;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.mapper.ClaimMapper;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.common.cache.OwnerScopedCacheEvictor;
import com.ceci.claimsworkbenchapi.common.exception.BusinessValidationException;
import com.ceci.claimsworkbenchapi.common.exception.ConflictException;
import com.ceci.claimsworkbenchapi.common.exception.ResourceNotFoundException;
import com.ceci.claimsworkbenchapi.common.exception.UnauthorizedException;
import com.ceci.claimsworkbenchapi.documents.entity.ClaimDocument;
import com.ceci.claimsworkbenchapi.documents.repository.ClaimDocumentRepository;
import com.ceci.claimsworkbenchapi.notifications.dto.ClaimNotificationEvent;
import com.ceci.claimsworkbenchapi.notifications.service.ClaimNotificationPort;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimEventResponse;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimWorkflowActionRequest;
import com.ceci.claimsworkbenchapi.workflow.dto.ClaimWorkflowActionResponse;
import com.ceci.claimsworkbenchapi.workflow.dto.WorkflowActionType;
import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import com.ceci.claimsworkbenchapi.workflow.mapper.ClaimWorkflowMapper;
import com.ceci.claimsworkbenchapi.workflow.repository.ClaimEventRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Slf4j
@Service
public class ClaimWorkflowService {

    private static final int MAX_DENIAL_REASON_LENGTH = 500;

    private final ClaimRepository claimRepository;
    private final ClaimEventRepository claimEventRepository;
    private final ClaimDocumentRepository claimDocumentRepository;
    private final UserAccountRepository userAccountRepository;
    private final CurrentUserProvider currentUserProvider;
    private final ClaimMapper claimMapper;
    private final ClaimWorkflowMapper claimWorkflowMapper;
    private final ClaimNotificationPort claimNotificationPort;
    private final TransactionOperations writeTransactionOperations;
    private final WorkflowReadCacheService workflowReadCacheService;
    private final OwnerScopedCacheEvictor cacheEvictor;

    @Autowired
    public ClaimWorkflowService(
            ClaimRepository claimRepository,
            ClaimEventRepository claimEventRepository,
            ClaimDocumentRepository claimDocumentRepository,
            UserAccountRepository userAccountRepository,
            CurrentUserProvider currentUserProvider,
            ClaimMapper claimMapper,
            ClaimWorkflowMapper claimWorkflowMapper,
            ClaimNotificationPort claimNotificationPort,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider,
            ObjectProvider<WorkflowReadCacheService> workflowReadCacheServiceProvider,
            ObjectProvider<OwnerScopedCacheEvictor> cacheEvictorProvider
    ) {
        this(
                claimRepository,
                claimEventRepository,
                claimDocumentRepository,
                userAccountRepository,
                currentUserProvider,
                claimMapper,
                claimWorkflowMapper,
                claimNotificationPort,
                createWriteTx(transactionManagerProvider.getIfAvailable()),
                workflowReadCacheServiceProvider.getIfAvailable(
                        () -> new WorkflowReadCacheService(claimRepository, claimEventRepository, claimWorkflowMapper)
                ),
                cacheEvictorProvider.getIfAvailable(
                        () -> new OwnerScopedCacheEvictor(null, new SimpleMeterRegistry())
                )
        );
    }

    public ClaimWorkflowService(
            ClaimRepository claimRepository,
            ClaimEventRepository claimEventRepository,
            ClaimDocumentRepository claimDocumentRepository,
            UserAccountRepository userAccountRepository,
            CurrentUserProvider currentUserProvider,
            ClaimMapper claimMapper,
            ClaimWorkflowMapper claimWorkflowMapper,
            ClaimNotificationPort claimNotificationPort
    ) {
        this(
                claimRepository,
                claimEventRepository,
                claimDocumentRepository,
                userAccountRepository,
                currentUserProvider,
                claimMapper,
                claimWorkflowMapper,
                claimNotificationPort,
                TransactionOperations.withoutTransaction()
        );
    }

    public ClaimWorkflowService(
            ClaimRepository claimRepository,
            ClaimEventRepository claimEventRepository,
            ClaimDocumentRepository claimDocumentRepository,
            UserAccountRepository userAccountRepository,
            CurrentUserProvider currentUserProvider,
            ClaimMapper claimMapper,
            ClaimWorkflowMapper claimWorkflowMapper,
            ClaimNotificationPort claimNotificationPort,
            TransactionOperations writeTransactionOperations
    ) {
        this(
                claimRepository,
                claimEventRepository,
                claimDocumentRepository,
                userAccountRepository,
                currentUserProvider,
                claimMapper,
                claimWorkflowMapper,
                claimNotificationPort,
                writeTransactionOperations,
                new WorkflowReadCacheService(claimRepository, claimEventRepository, claimWorkflowMapper),
                new OwnerScopedCacheEvictor(null, new SimpleMeterRegistry())
        );
    }

    public ClaimWorkflowService(
            ClaimRepository claimRepository,
            ClaimEventRepository claimEventRepository,
            ClaimDocumentRepository claimDocumentRepository,
            UserAccountRepository userAccountRepository,
            CurrentUserProvider currentUserProvider,
            ClaimMapper claimMapper,
            ClaimWorkflowMapper claimWorkflowMapper,
            ClaimNotificationPort claimNotificationPort,
            TransactionOperations writeTransactionOperations,
            WorkflowReadCacheService workflowReadCacheService,
            OwnerScopedCacheEvictor cacheEvictor
    ) {
        this.claimRepository = Objects.requireNonNull(claimRepository);
        this.claimEventRepository = Objects.requireNonNull(claimEventRepository);
        this.claimDocumentRepository = Objects.requireNonNull(claimDocumentRepository);
        this.userAccountRepository = Objects.requireNonNull(userAccountRepository);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.claimMapper = Objects.requireNonNull(claimMapper);
        this.claimWorkflowMapper = Objects.requireNonNull(claimWorkflowMapper);
        this.claimNotificationPort = Objects.requireNonNull(claimNotificationPort);
        this.writeTransactionOperations = Objects.requireNonNull(writeTransactionOperations);
        this.workflowReadCacheService = Objects.requireNonNull(workflowReadCacheService);
        this.cacheEvictor = Objects.requireNonNull(cacheEvictor);
    }

    @Transactional(readOnly = true)
    public List<ClaimEventResponse> listClaimEvents(UUID claimId) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        return workflowReadCacheService.listClaimEvents(currentUser, claimId);
    }

    public ClaimWorkflowActionResponse executeAction(
            UUID claimId,
            ClaimWorkflowActionRequest request,
            String ifMatchHeader
    ) {
        AuthenticatedUser currentUser = currentUserProvider.getCurrentUser();
        TransitionCommitResult commitResult = Objects.requireNonNull(writeTransactionOperations.execute(txStatus -> {
            UserAccount actorUser = userAccountRepository.findById(currentUser.id())
                    .orElseThrow(() -> new UnauthorizedException("Authenticated user account no longer exists"));
            Claim claim = findOwnedClaim(claimId, currentUser.id());

            Long expectedVersion = resolveOptionalExpectedVersion(ifMatchHeader, request.version());
            if (expectedVersion != null && !Objects.equals(claim.getVersion(), expectedVersion)) {
                throw new ConflictException(
                        "Claim version mismatch: current version is " + claim.getVersion()
                                + " but request specified " + expectedVersion
                );
            }

            WorkflowActionType action = request.action();
            ClaimStatus previousStatus = claim.getStatus();
            if (previousStatus != action.getRequiredFromStatus()) {
                throw new BusinessValidationException(
                        "Action " + action.name() + " is not allowed when claim is in status " + previousStatus
                );
            }

            String normalizedComment = trimToNull(request.comment());
            if (action.isCommentRequired() && normalizedComment == null) {
                throw new BusinessValidationException(
                        "A rejection comment is required for action " + action.name()
                );
            }

            claim.setStatus(action.getTargetStatus());
            if (action.getRejectionPrefix() != null) {
                claim.setRejectionComment(normalizedComment);
                claim.setDenialReason(formatDenialReason(action.getRejectionPrefix(), normalizedComment));
            }
            claim.setUpdatedAt(Instant.now());

            Claim savedClaim;
            try {
                savedClaim = claimRepository.saveAndFlush(claim);
            } catch (ObjectOptimisticLockingFailureException ex) {
                throw new ConflictException("Claim was modified concurrently; reload and retry");
            }

            String auditComment = normalizedComment != null ? normalizedComment : action.getDefaultAuditComment();
            ClaimEvent auditEvent = claimEventRepository.save(
                    ClaimEvent.builder()
                            .claim(savedClaim)
                            .fromStatus(previousStatus)
                            .toStatus(action.getTargetStatus())
                            .actorUser(actorUser)
                            .workflowRoleActed(action.getWorkflowRoleActed())
                            .action(action.getAuditAction())
                            .comment(auditComment)
                            .build()
            );

            List<ClaimDocument> documents = claimDocumentRepository
                    .findByClaimIdAndClaimOwnerUserIdOrderByUploadedAtDesc(claimId, currentUser.id());
            List<ClaimNotificationEvent> notifications = claimWorkflowMapper.toNotificationEvents(
                    action,
                    savedClaim,
                    actorUser.getName(),
                    auditComment,
                    documents
            );

            boolean dispatchInTx = claimNotificationPort.persistsInCurrentTransaction();
            if (dispatchInTx) {
                for (ClaimNotificationEvent notification : notifications) {
                    claimNotificationPort.publish(notification);
                }
            }

            ClaimDetailResponse claimResponse = claimMapper.toDetailResponse(savedClaim, currentUser);
            ClaimEventResponse eventResponse = claimWorkflowMapper.toEventResponse(auditEvent);
            ClaimWorkflowActionResponse response = new ClaimWorkflowActionResponse(
                    claimResponse,
                    eventResponse,
                    WorkflowActionType.availableActionsFor(savedClaim.getStatus())
            );
            return new TransitionCommitResult(response, dispatchInTx ? List.of() : notifications);
        }));

        // Evict stale owner-scoped claim, summary, list, and audit caches cleanly after DB commit
        cacheEvictor.evictOnClaimMutation(currentUser.id(), claimId);

        // Dispatch direct notifications strictly after DB commit when outbox persistence is inactive
        if (!commitResult.notifications().isEmpty()) {
            dispatchNotifications(commitResult.notifications(), claimId);
        }
        return commitResult.response();
    }

    private void dispatchNotifications(List<ClaimNotificationEvent> notifications, UUID claimId) {
        for (ClaimNotificationEvent notification : notifications) {
            try {
                claimNotificationPort.publish(notification);
            } catch (RuntimeException ex) {
                log.error("Notification dispatch failed for type={} claimId={}",
                        notification.type(), claimId, ex);
            }
        }
    }

    private Claim findOwnedClaim(UUID claimId, UUID ownerUserId) {
        return claimRepository.findWithDetailsByIdAndOwnerUserId(claimId, ownerUserId)
                .orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + claimId));
    }

    private static TransactionOperations createWriteTx(PlatformTransactionManager transactionManager) {
        return transactionManager == null
                ? TransactionOperations.withoutTransaction()
                : new TransactionTemplate(transactionManager);
    }

    private static Long resolveOptionalExpectedVersion(String ifMatchHeader, Long bodyVersion) {
        Long headerVersion = parseIfMatchHeader(ifMatchHeader);
        if (bodyVersion != null && bodyVersion < 0) {
            throw new BusinessValidationException("Claim version must not be negative");
        }
        if (headerVersion != null && bodyVersion != null && !headerVersion.equals(bodyVersion)) {
            throw new BusinessValidationException("If-Match version does not match request body version");
        }
        return headerVersion != null ? headerVersion : bodyVersion;
    }

    private static Long parseIfMatchHeader(String ifMatchHeader) {
        if (ifMatchHeader == null) {
            return null;
        }
        String trimmed = ifMatchHeader.trim();
        if (trimmed.isEmpty()) {
            throw new BusinessValidationException("Malformed If-Match header: value must not be blank");
        }
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length() >= 2) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        if (trimmed.isEmpty()) {
            throw new BusinessValidationException("Malformed If-Match header: " + ifMatchHeader);
        }
        try {
            long parsed = Long.parseLong(trimmed);
            if (parsed < 0) {
                throw new BusinessValidationException("Malformed If-Match header: version must not be negative");
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw new BusinessValidationException("Malformed If-Match header: " + ifMatchHeader);
        }
    }

    private static String formatDenialReason(String prefix, String comment) {
        String combined = prefix + comment;
        if (combined.length() <= MAX_DENIAL_REASON_LENGTH) {
            return combined;
        }
        return combined.substring(0, MAX_DENIAL_REASON_LENGTH - 3) + "...";
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record TransitionCommitResult(
            ClaimWorkflowActionResponse response,
            List<ClaimNotificationEvent> notifications
    ) {
    }
}
