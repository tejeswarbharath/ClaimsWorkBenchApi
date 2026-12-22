package com.ceci.claimsworkbenchapi.workflow.service;

import com.ceci.claimsworkbenchapi.auth.entity.UserAccount;
import com.ceci.claimsworkbenchapi.auth.entity.UserRole;
import com.ceci.claimsworkbenchapi.auth.repository.UserAccountRepository;
import com.ceci.claimsworkbenchapi.claims.dto.ClaimCreatedDomainEvent;
import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.repository.ClaimRepository;
import com.ceci.claimsworkbenchapi.workflow.entity.ClaimEvent;
import com.ceci.claimsworkbenchapi.workflow.entity.WorkflowRole;
import com.ceci.claimsworkbenchapi.workflow.repository.ClaimEventRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimAuditListenerTest {

    @Test
    void shouldAppendInitialSubmittedClaimEventOnClaimCreatedDomainEvent() {
        UUID claimId = UUID.randomUUID();
        UUID actorId = UUID.randomUUID();

        Claim claimRef = Claim.builder().id(claimId).status(ClaimStatus.SUBMITTED).build();
        UserAccount actorRef = UserAccount.builder()
                .id(actorId)
                .name("Maya Lin")
                .email("contributor@protectyou.insure")
                .passwordHash("hash")
                .role(UserRole.CONTRIBUTOR)
                .build();

        List<ClaimEvent> savedEvents = new ArrayList<>();

        ClaimEventRepository eventRepo = new ClaimEventRepository() {
            @Override
            public ClaimEvent save(ClaimEvent event) {
                savedEvents.add(event);
                return event;
            }

            @Override
            public Optional<ClaimEvent> findById(UUID id) {
                return Optional.empty();
            }

            @Override
            public List<ClaimEvent> findByClaimIdOrderByCreatedAtAsc(UUID cId) {
                return List.of();
            }

            @Override
            public List<ClaimEvent> findByClaimIdAndClaimOwnerUserIdOrderByCreatedAtAsc(UUID cId, UUID ownerUserId) {
                return List.of();
            }
        };

        ClaimRepository claimRepo = stubProxy(ClaimRepository.class, (method, args) -> {
            if ("getReferenceById".equals(method.getName()) && claimId.equals(args[0])) {
                return claimRef;
            }
            throw new UnsupportedOperationException("Unexpected ClaimRepository call: " + method.getName());
        });

        UserAccountRepository userRepo = stubProxy(UserAccountRepository.class, (method, args) -> {
            if ("getReferenceById".equals(method.getName()) && actorId.equals(args[0])) {
                return actorRef;
            }
            throw new UnsupportedOperationException("Unexpected UserAccountRepository call: " + method.getName());
        });

        ClaimAuditListener listener = new ClaimAuditListener(eventRepo, claimRepo, userRepo);
        listener.onClaimCreated(new ClaimCreatedDomainEvent(claimId, actorId, "Claim submitted"));

        assertThat(savedEvents).hasSize(1);
        ClaimEvent saved = savedEvents.getFirst();
        assertThat(saved.getClaim()).isSameAs(claimRef);
        assertThat(saved.getActorUser()).isSameAs(actorRef);
        assertThat(saved.getFromStatus()).isNull();
        assertThat(saved.getToStatus()).isEqualTo(ClaimStatus.SUBMITTED);
        assertThat(saved.getWorkflowRoleActed()).isEqualTo(WorkflowRole.SUBMITTER);
        assertThat(saved.getAction()).isEqualTo("CLAIM_SUBMITTED");
        assertThat(saved.getComment()).isEqualTo("Claim submitted");
    }

    @FunctionalInterface
    private interface MethodHandler {
        Object handle(java.lang.reflect.Method method, Object[] args);
    }

    @SuppressWarnings("unchecked")
    private static <T> T stubProxy(Class<T> iface, MethodHandler handler) {
        return (T) Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[]{iface},
                (proxy, method, args) -> {
                    if (method.getDeclaringClass() == Object.class) {
                        return switch (method.getName()) {
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            case "toString" -> iface.getSimpleName() + "Stub";
                            default -> null;
                        };
                    }
                    return handler.handle(method, args);
                }
        );
    }
}
