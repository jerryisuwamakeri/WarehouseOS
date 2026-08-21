package com.warehouse.grain.spoilage.domain;

import com.warehouse.grain.common.BaseEntity;
import com.warehouse.grain.lot.domain.GrainLot;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * A point-in-time spoilage risk evaluation of a lot.
 *
 * <p>The per-factor breakdown is kept as JSON rather than columns so the factor
 * set can change without a migration, and so an operator can always see why a
 * lot scored what it did on the day it was scored.
 */
@Entity
@Table(name = "spoilage_assessments")
@Getter
@Setter
@NoArgsConstructor
public class SpoilageAssessment extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "grain_lot_id", nullable = false)
    private GrainLot grainLot;

    @Column(name = "assessed_at", nullable = false)
    private Instant assessedAt;

    /** Composite score, 0 (safe) to 100 (imminent loss). */
    @Column(name = "score", nullable = false)
    private int score;

    @Enumerated(EnumType.STRING)
    @Column(name = "risk_level", nullable = false, length = 20)
    private RiskLevel riskLevel;

    // LONGTEXT rather than a JSON column: the breakdown is read back whole and
    // never queried into, so the portability is worth more than JSON operators.
    @JdbcTypeCode(SqlTypes.LONGVARCHAR)
    @Column(name = "factors_json", nullable = false)
    private String factorsJson;

    /** Days the lot can still be held safely at its current moisture and temperature. */
    @Column(name = "allowable_storage_days")
    private Integer allowableStorageDays;

    @Column(name = "recommended_action", length = 500)
    private String recommendedAction;

    @Enumerated(EnumType.STRING)
    @Column(name = "triggered_by", nullable = false, length = 40)
    private AssessmentTrigger triggeredBy;
}
