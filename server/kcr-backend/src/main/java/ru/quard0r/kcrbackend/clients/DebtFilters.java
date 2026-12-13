package ru.quard0r.kcrbackend.clients;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import org.springframework.data.jpa.domain.Specification;
import ru.quard0r.kcrbackend.clients.dto.WorklistFilterRequest;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.snapshots.model.DocumentTransferSnapshot;
import ru.quard0r.kcrbackend.snapshots.model.DynamicsCategory;

public final class DebtFilters {

    private DebtFilters() {}

    public static Specification<Client> matching(WorklistFilterRequest request) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (request.hadUntransferredDocuments() != null) {
                Predicate hadDebt = existsSnapshot(
                        root,
                        query,
                        cb,
                        (snapshot, subquery) -> cb.greaterThan(snapshot.<Integer>get("notTransferredDocuments"), 0));
                predicates.add(Boolean.TRUE.equals(request.hadUntransferredDocuments()) ? hadDebt : cb.not(hadDebt));
            }
            if (Boolean.TRUE.equals(request.hasDebt())) {
                predicates.add(existsLatestSnapshot(
                        root,
                        query,
                        cb,
                        (snapshot, subquery) -> cb.greaterThan(snapshot.<Integer>get("notTransferredDocuments"), 0)));
            }
            if (request.minDebt() != null) {
                Predicate latestCoversDebt = existsLatestSnapshot(
                        root,
                        query,
                        cb,
                        (snapshot, subquery) -> cb.greaterThanOrEqualTo(
                                snapshot.<Integer>get("notTransferredDocuments"), request.minDebt()));
                if (request.minDebt() <= 0) {
                    predicates.add(cb.or(hasNoSnapshots(root, query, cb), latestCoversDebt));
                } else {
                    predicates.add(latestCoversDebt);
                }
            }
            if (request.minUntransferredPercent() != null) {
                Predicate latestMatches = existsLatestSnapshot(
                        root,
                        query,
                        cb,
                        (snapshot, subquery) -> cb.or(
                                cb.equal(snapshot.get("dynamicsCategory"), DynamicsCategory.NEWCOMER_RISK),
                                cb.and(
                                        cb.greaterThan(snapshot.<Integer>get("totalDocuments"), 0),
                                        cb.greaterThanOrEqualTo(
                                                percentNotTransferred(cb, snapshot),
                                                request.minUntransferredPercent()))));
                if (request.minUntransferredPercent() <= 0.0) {
                    predicates.add(cb.or(hasNoSnapshots(root, query, cb), latestMatches));
                } else {
                    predicates.add(latestMatches);
                }
            }
            if (request.maxUntransferredPercent() != null) {
                Predicate latestMatches = existsLatestSnapshot(
                        root,
                        query,
                        cb,
                        (snapshot, subquery) -> cb.or(
                                cb.or(
                                        cb.isNull(snapshot.get("totalDocuments")),
                                        cb.lessThanOrEqualTo(snapshot.<Integer>get("totalDocuments"), 0)),
                                cb.lessThanOrEqualTo(
                                        percentNotTransferred(cb, snapshot), request.maxUntransferredPercent())));
                if (request.maxUntransferredPercent() >= 0.0) {
                    predicates.add(cb.or(hasNoSnapshots(root, query, cb), latestMatches));
                } else {
                    predicates.add(latestMatches);
                }
            }
            if (Boolean.TRUE.equals(request.lowDynamics())) {
                predicates.add(existsLatestSnapshot(
                        root,
                        query,
                        cb,
                        (snapshot, subquery) -> snapshot.get("dynamicsCategory")
                                .in(DynamicsCategory.UNCHANGED_OR_GROWING, DynamicsCategory.PERSISTENT)));
            }
            if (request.dynamicsCategory() != null) {
                Predicate latestMatches = existsLatestSnapshot(
                        root,
                        query,
                        cb,
                        (snapshot, subquery) -> cb.equal(snapshot.get("dynamicsCategory"), request.dynamicsCategory()));
                if (request.dynamicsCategory() == DynamicsCategory.NO_DEBT) {
                    predicates.add(cb.or(hasNoSnapshots(root, query, cb), latestMatches));
                } else {
                    predicates.add(latestMatches);
                }
            }
            if (request.dynamicsCategories() != null
                    && !request.dynamicsCategories().isEmpty()) {
                Predicate latestMatches = existsLatestSnapshot(
                        root,
                        query,
                        cb,
                        (snapshot, subquery) -> snapshot.get("dynamicsCategory").in(request.dynamicsCategories()));
                if (request.dynamicsCategories().contains(DynamicsCategory.NO_DEBT)) {
                    predicates.add(cb.or(hasNoSnapshots(root, query, cb), latestMatches));
                } else {
                    predicates.add(latestMatches);
                }
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
    }

    private static Predicate existsSnapshot(
            Root<Client> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            BiFunction<Root<DocumentTransferSnapshot>, Subquery<Long>, Predicate> condition) {
        Subquery<Long> subquery = query.subquery(Long.class);
        Root<DocumentTransferSnapshot> snapshot = subquery.from(DocumentTransferSnapshot.class);
        subquery.select(snapshot.<Long>get("id"));
        subquery.where(cb.equal(snapshot.get("client").get("id"), root.get("id")), condition.apply(snapshot, subquery));
        return cb.exists(subquery);
    }

    private static Predicate existsLatestSnapshot(
            Root<Client> root,
            CriteriaQuery<?> query,
            CriteriaBuilder cb,
            BiFunction<Root<DocumentTransferSnapshot>, Subquery<Long>, Predicate> condition) {
        return existsSnapshot(
                root,
                query,
                cb,
                (snapshot, subquery) ->
                        cb.and(isLatestSnapshot(root, subquery, cb, snapshot), condition.apply(snapshot, subquery)));
    }

    private static Predicate hasNoSnapshots(Root<Client> root, CriteriaQuery<?> query, CriteriaBuilder cb) {
        return cb.not(existsSnapshot(root, query, cb, (snapshot, subquery) -> cb.conjunction()));
    }

    private static Predicate isLatestSnapshot(
            Root<Client> root, Subquery<Long> subquery, CriteriaBuilder cb, Root<DocumentTransferSnapshot> snapshot) {
        Subquery<Long> newerExists = subquery.subquery(Long.class);
        Root<DocumentTransferSnapshot> newer = newerExists.from(DocumentTransferSnapshot.class);
        newerExists.select(newer.<Long>get("id"));
        newerExists.where(
                cb.equal(newer.get("client").get("id"), root.get("id")),
                cb.or(
                        cb.greaterThan(newer.<LocalDate>get("snapshotDate"), snapshot.<LocalDate>get("snapshotDate")),
                        cb.and(
                                cb.equal(newer.<LocalDate>get("snapshotDate"), snapshot.<LocalDate>get("snapshotDate")),
                                cb.greaterThan(newer.<Long>get("id"), snapshot.<Long>get("id")))));
        return cb.not(cb.exists(newerExists));
    }

    private static Expression<Double> percentNotTransferred(
            CriteriaBuilder cb, Root<DocumentTransferSnapshot> snapshot) {
        Expression<BigDecimal> hundredScaled = cb.toBigDecimal(
                cb.prod(cb.toBigDecimal(snapshot.<Integer>get("notTransferredDocuments")), cb.literal(100)));
        Expression<BigDecimal> percent =
                cb.toBigDecimal(cb.quot(hundredScaled, cb.toBigDecimal(snapshot.<Integer>get("totalDocuments"))));
        return cb.function("round", Double.class, percent, cb.literal(2));
    }
}
