package com.ceci.claimsworkbenchapi.workflow.entity;

import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import org.hibernate.annotations.Immutable;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClaimEventTest {

    @Test
    void shouldBeAnnotatedImmutableAndHaveNoSetters() {
        assertThat(ClaimEvent.class.isAnnotationPresent(Immutable.class)).isTrue();
        List<String> setterNames = Arrays.stream(ClaimEvent.class.getMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("set"))
                .toList();
        assertThat(setterNames).isEmpty();
    }

    @Test
    void shouldRejectUpdateAndDeleteLifecycleHooks() {
        ClaimEvent event = ClaimEvent.builder()
                .toStatus(ClaimStatus.SUBMITTED)
                .workflowRoleActed(WorkflowRole.SUBMITTER)
                .action("CLAIM_SUBMITTED")
                .build();

        event.onCreate();
        assertThat(event.getCreatedAt()).isNotNull();
        assertThatThrownBy(event::onUpdate).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(event::onDelete).isInstanceOf(UnsupportedOperationException.class);
    }
}
