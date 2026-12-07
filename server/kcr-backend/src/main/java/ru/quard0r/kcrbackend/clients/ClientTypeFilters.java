package ru.quard0r.kcrbackend.clients;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.data.jpa.domain.Specification;
import ru.quard0r.kcrbackend.clients.model.Client;
import ru.quard0r.kcrbackend.clients.model.ClientType;
import ru.quard0r.kcrbackend.snapshots.NewcomerPolicy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;

public final class ClientTypeFilters {

    private ClientTypeFilters() {
    }

    public static Specification<Client> anyOf(Collection<ClientType> types, LocalDate today) {
        return (root, query, cb) -> {
            if (types == null || types.isEmpty()) {
                return cb.conjunction();
            }
            query.distinct(true);
            Predicate storedMatch = root.joinSet("types", JoinType.LEFT).in(types);
            if (!types.contains(ClientType.NEWCOMER)) {
                return storedMatch;
            }
            return cb.or(storedMatch, autoNewcomer(root, cb, today));
        };
    }

    public static Specification<Client> noneOf(Collection<ClientType> types, LocalDate today) {
        return (root, query, cb) -> {
            if (types == null || types.isEmpty()) {
                return cb.conjunction();
            }
            query.distinct(true);
            jakarta.persistence.criteria.Subquery<Long> storedTypeExists = query.subquery(Long.class);
            Root<Client> subRoot = storedTypeExists.from(Client.class);
            storedTypeExists.select(subRoot.get("id"));
            storedTypeExists.where(
                    cb.equal(subRoot.get("id"), root.get("id")),
                    subRoot.joinSet("types", JoinType.INNER).in(types));
            Predicate storedAbsent = cb.not(cb.exists(storedTypeExists));
            if (!types.contains(ClientType.NEWCOMER)) {
                return storedAbsent;
            }
            return cb.and(storedAbsent, cb.not(autoNewcomer(root, cb, today)));
        };
    }

    private static Predicate autoNewcomer(Root<Client> root, CriteriaBuilder cb, LocalDate today) {
        LocalDate newcomerSince = today.minusMonths(NewcomerPolicy.NEWCOMER_MONTHS);
        return cb.or(
                cb.and(
                        cb.isNotNull(root.<LocalDate>get("workStartDate")),
                        cb.greaterThan(root.<LocalDate>get("workStartDate"), newcomerSince)),
                cb.and(
                        cb.isNull(root.<LocalDate>get("workStartDate")),
                        cb.greaterThan(
                                cb.function("date", LocalDate.class, root.<Instant>get("createdAt")),
                                newcomerSince)));
    }
}
