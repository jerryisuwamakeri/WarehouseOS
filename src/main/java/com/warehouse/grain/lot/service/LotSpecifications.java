package com.warehouse.grain.lot.service;

import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.domain.LotStatus;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Builds the inventory query from a {@link LotSearchCriteria}. */
public final class LotSpecifications {

    private static final Set<LotStatus> CLOSED_STATUSES =
            Set.of(LotStatus.DEPLETED, LotStatus.DISPOSED);

    private LotSpecifications() {
    }

    public static Specification<GrainLot> matching(LotSearchCriteria criteria) {
        return (root, query, builder) -> {
            List<Predicate> predicates = new ArrayList<>();

            // Listing screens show the commodity, warehouse, and bin for every
            // row, so fetch them up front rather than taking an N+1 hit. The
            // count query Spring issues for the page total has no result type
            // to fetch into, so it is left alone.
            if (query != null && Long.class != query.getResultType()) {
                root.fetch("grainType", JoinType.LEFT);
                root.fetch("warehouse", JoinType.LEFT);
                root.fetch("storageBin", JoinType.LEFT);
                root.fetch("supplier", JoinType.LEFT);
                query.distinct(true);
            }

            if (criteria.grainTypeId() != null) {
                predicates.add(builder.equal(root.get("grainType").get("id"), criteria.grainTypeId()));
            }
            if (criteria.warehouseId() != null) {
                predicates.add(builder.equal(root.get("warehouse").get("id"), criteria.warehouseId()));
            }
            if (criteria.storageBinId() != null) {
                predicates.add(builder.equal(root.get("storageBin").get("id"), criteria.storageBinId()));
            }
            if (criteria.supplierId() != null) {
                predicates.add(builder.equal(root.get("supplier").get("id"), criteria.supplierId()));
            }
            if (criteria.status() != null) {
                predicates.add(builder.equal(root.get("status"), criteria.status()));
            }
            if (criteria.grade() != null) {
                predicates.add(builder.equal(root.get("grade"), criteria.grade()));
            }
            if (criteria.riskLevel() != null) {
                predicates.add(builder.equal(root.get("spoilageRiskLevel"), criteria.riskLevel()));
            }
            if (criteria.intakeFrom() != null) {
                predicates.add(builder.greaterThanOrEqualTo(
                        root.get("intakeDate"), criteria.intakeFrom()));
            }
            if (criteria.intakeTo() != null) {
                predicates.add(builder.lessThanOrEqualTo(root.get("intakeDate"), criteria.intakeTo()));
            }
            if (criteria.expiringBefore() != null) {
                predicates.add(builder.lessThanOrEqualTo(
                        root.get("expiryDate"), criteria.expiringBefore()));
            }
            if (!Boolean.FALSE.equals(criteria.excludeClosed())) {
                predicates.add(builder.not(root.get("status").in(CLOSED_STATUSES)));
            }
            if (criteria.search() != null && !criteria.search().isBlank()) {
                String pattern = "%" + criteria.search().trim().toLowerCase() + "%";
                predicates.add(builder.or(
                        builder.like(builder.lower(root.get("lotCode")), pattern),
                        builder.like(builder.lower(root.get("supplier").get("name")), pattern)));
            }

            return builder.and(predicates.toArray(new Predicate[0]));
        };
    }
}
