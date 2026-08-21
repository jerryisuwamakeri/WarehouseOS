package com.warehouse.grain.quality.domain;

import com.warehouse.grain.common.BaseEntity;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.GrainLot;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * A formal quality assessment of a lot.
 *
 * <p>Both the grade the rules engine derived and the grade actually applied are
 * stored. They differ only when an inspector overrides the computed result, and
 * keeping both makes those overrides auditable.
 */
@Entity
@Table(name = "quality_inspections")
@Getter
@Setter
@NoArgsConstructor
public class QualityInspection extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "grain_lot_id", nullable = false)
    private GrainLot grainLot;

    @Column(name = "inspected_at", nullable = false)
    private Instant inspectedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "inspection_type", nullable = false, length = 30)
    private InspectionType inspectionType;

    @Column(name = "moisture_pct", nullable = false, precision = 5, scale = 2)
    private BigDecimal moisturePct;

    @Column(name = "temperature_c", precision = 5, scale = 2)
    private BigDecimal temperatureC;

    /** Chaff, stones, dust and other non-grain material. */
    @Column(name = "foreign_matter_pct", nullable = false, precision = 5, scale = 2)
    private BigDecimal foreignMatterPct = BigDecimal.ZERO;

    @Column(name = "broken_grains_pct", nullable = false, precision = 5, scale = 2)
    private BigDecimal brokenGrainsPct = BigDecimal.ZERO;

    @Column(name = "insect_damage_pct", nullable = false, precision = 5, scale = 2)
    private BigDecimal insectDamagePct = BigDecimal.ZERO;

    @Column(name = "mould_damage_pct", nullable = false, precision = 5, scale = 2)
    private BigDecimal mouldDamagePct = BigDecimal.ZERO;

    /** Total aflatoxin. Null when the lot has not been assayed. */
    @Column(name = "aflatoxin_ppb", precision = 8, scale = 2)
    private BigDecimal aflatoxinPpb;

    /** Bulk density in kg per hectolitre; low values indicate shrivelled grain. */
    @Column(name = "test_weight_kg_hl", precision = 6, scale = 2)
    private BigDecimal testWeightKgHl;

    @Enumerated(EnumType.STRING)
    @Column(name = "computed_grade", nullable = false, length = 20)
    private GrainGrade computedGrade;

    @Enumerated(EnumType.STRING)
    @Column(name = "assigned_grade", nullable = false, length = 20)
    private GrainGrade assignedGrade;

    @Column(name = "override_reason", length = 500)
    private String overrideReason;

    @Column(name = "inspector", nullable = false, length = 60)
    private String inspector;

    @Column(name = "notes", length = 1000)
    private String notes;

    public boolean isOverridden() {
        return computedGrade != assignedGrade;
    }
}
