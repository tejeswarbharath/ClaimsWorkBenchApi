package com.ceci.claimsworkbenchapi.claims.repository;

import com.ceci.claimsworkbenchapi.claims.entity.Claim;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimStatus;
import com.ceci.claimsworkbenchapi.claims.entity.ClaimingAsset;
import com.ceci.claimsworkbenchapi.claims.entity.Market;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.domain.Specification;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ClaimSpecificationsTest {

    @Test
    void shouldAlwaysEnforceOwnerScopeAndInnerJoinsWhenOptionalFiltersAreOmitted() {
        UUID ownerId = UUID.randomUUID();
        CriteriaRecorder recorder = new CriteriaRecorder();

        Specification<Claim> spec = ClaimSpecifications.withFilters(ownerId, "   ", null, null, null, null);
        Predicate result = spec.toPredicate(recorder.root(), recorder.query(), recorder.cb());

        assertThat(result).isNotNull();
        assertThat(recorder.joins).containsExactly("claimant:INNER", "policy:INNER");
        assertThat(recorder.equalsPredicates).containsExactly("ownerUser.id=" + ownerId);
        assertThat(recorder.likePredicates).isEmpty();
    }

    @Test
    void shouldOmitOwnerFilterWhenOwnerUserIdIsNullForSharedWorkbenchViews() {
        CriteriaRecorder recorder = new CriteriaRecorder();

        Specification<Claim> spec = ClaimSpecifications.withFilters(null, "   ", ClaimStatus.SUBMITTED, null, null, null);
        Predicate result = spec.toPredicate(recorder.root(), recorder.query(), recorder.cb());

        assertThat(result).isNotNull();
        assertThat(recorder.equalsPredicates).containsExactly("status=SUBMITTED");
    }

    @Test
    void shouldBuildAllFiltersEscapeWildcardsAndMatchUuidSearch() {
        UUID ownerId = UUID.randomUUID();
        UUID searchUuid = UUID.randomUUID();
        CriteriaRecorder recorder = new CriteriaRecorder();

        Specification<Claim> spec = ClaimSpecifications.withFilters(
                ownerId,
                searchUuid.toString(),
                ClaimStatus.PENDING_DIRECTOR_APPROVAL,
                Market.UK,
                ClaimingAsset.CARS,
                "100%_adj\\test"
        );
        spec.toPredicate(recorder.root(), recorder.query(), recorder.cb());

        assertThat(recorder.equalsPredicates).containsExactlyInAnyOrder(
                "ownerUser.id=" + ownerId,
                "status=PENDING_DIRECTOR_APPROVAL",
                "policy.market=UK",
                "claimingAsset=CARS",
                "id=" + searchUuid
        );
        assertThat(recorder.likePredicates).contains(
                "lower(claimAdjusterEmail) LIKE %100\\%\\_adj\\\\test% ESCAPE '\\'",
                "lower(claimAdjusterName) LIKE %100\\%\\_adj\\\\test% ESCAPE '\\'",
                "lower(claimant.name) LIKE %" + searchUuid + "% ESCAPE '\\'",
                "lower(policy.insuranceName) LIKE %" + searchUuid + "% ESCAPE '\\'",
                "lower(incidentLocation) LIKE %" + searchUuid + "% ESCAPE '\\'",
                "lower(partnerRepairCompany) LIKE %" + searchUuid + "% ESCAPE '\\'"
        );
    }

    @Test
    void shouldOmitIdEqualityWhenSearchIsNotAUuid() {
        UUID ownerId = UUID.randomUUID();
        CriteriaRecorder recorder = new CriteriaRecorder();

        Specification<Claim> spec = ClaimSpecifications.withFilters(
                ownerId,
                "  Alice_50%  ",
                null,
                null,
                null,
                null
        );
        spec.toPredicate(recorder.root(), recorder.query(), recorder.cb());

        assertThat(recorder.equalsPredicates).containsExactly("ownerUser.id=" + ownerId);
        assertThat(recorder.likePredicates).contains(
                "lower(claimant.name) LIKE %alice\\_50\\%% ESCAPE '\\'",
                "lower(claimant.email) LIKE %alice\\_50\\%% ESCAPE '\\'"
        );
    }

    private static final class CriteriaRecorder {
        final List<String> joins = new ArrayList<>();
        final List<String> equalsPredicates = new ArrayList<>();
        final List<String> likePredicates = new ArrayList<>();

        @SuppressWarnings("unchecked")
        Root<Claim> root() {
            return createPathProxy(Root.class, "");
        }

        @SuppressWarnings("unchecked")
        CriteriaQuery<?> query() {
            return (CriteriaQuery<?>) Proxy.newProxyInstance(
                    CriteriaQuery.class.getClassLoader(),
                    new Class<?>[]{CriteriaQuery.class},
                    (proxy, method, args) -> null
            );
        }

        CriteriaBuilder cb() {
            return (CriteriaBuilder) Proxy.newProxyInstance(
                    CriteriaBuilder.class.getClassLoader(),
                    new Class<?>[]{CriteriaBuilder.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "equal" -> {
                            equalsPredicates.add(describeExpr(args[0]) + "=" + args[1]);
                            yield predicateProxy("equal");
                        }
                        case "lower" -> exprProxy("lower(" + describeExpr(args[0]) + ")");
                        case "like" -> {
                            String escape = args.length >= 3 ? " ESCAPE '" + args[2] + "'" : "";
                            likePredicates.add(describeExpr(args[0]) + " LIKE " + args[1] + escape);
                            yield predicateProxy("like");
                        }
                        case "or" -> predicateProxy("or");
                        case "and" -> predicateProxy("and");
                        default -> throw new UnsupportedOperationException("Unexpected CriteriaBuilder call: " + method.getName());
                    }
            );
        }

        @SuppressWarnings("unchecked")
        private <T> T createPathProxy(Class<T> type, String prefix) {
            return (T) Proxy.newProxyInstance(
                    type.getClassLoader(),
                    new Class<?>[]{type},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "get" -> {
                            String attr = (String) args[0];
                            String next = prefix.isEmpty() ? attr : prefix + "." + attr;
                            yield createPathProxy(Path.class, next);
                        }
                        case "join" -> {
                            String attr = (String) args[0];
                            JoinType joinType = (JoinType) args[1];
                            joins.add(attr + ":" + joinType.name());
                            String next = prefix.isEmpty() ? attr : prefix + "." + attr;
                            yield createPathProxy(Join.class, next);
                        }
                        case "toString" -> prefix;
                        default -> null;
                    }
            );
        }

        private static Expression<?> exprProxy(String label) {
            return (Expression<?>) Proxy.newProxyInstance(
                    Expression.class.getClassLoader(),
                    new Class<?>[]{Expression.class},
                    (proxy, method, args) -> "toString".equals(method.getName()) ? label : null
            );
        }

        private static Predicate predicateProxy(String label) {
            return (Predicate) Proxy.newProxyInstance(
                    Predicate.class.getClassLoader(),
                    new Class<?>[]{Predicate.class},
                    (proxy, method, args) -> "toString".equals(method.getName()) ? label : null
            );
        }

        private static String describeExpr(Object arg) {
            return String.valueOf(arg);
        }
    }
}
