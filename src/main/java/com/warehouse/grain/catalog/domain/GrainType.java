package com.warehouse.grain.catalog.domain;

import com.warehouse.grain.common.AuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

/**
 * A stored commodity together with the agronomic thresholds that govern it.
 *
 * <p>These thresholds are the single source of truth for both grading and
 * spoilage scoring, so changing them here changes how every lot of that
 * commodity is judged from the next assessment onwards.
 */
@Entity
@Table(name = "grain_types")
@Getter
@Setter
@NoArgsConstructor
public class GrainType extends AuditableEntity {

    @Column(name = "code", nullable = false, length = 30, unique = true)
    private String code;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    /** Moisture at or below which the commodity keeps for its full shelf life. */
    @Column(name = "safe_moisture_pct", nullable = false, precision = 5, scale = 2)
    private BigDecimal safeMoisturePct;

    /** Moisture above which the lot must be dried before it can be binned. */
    @Column(name = "critical_moisture_pct", nullable = false, precision = 5, scale = 2)
    private BigDecimal criticalMoisturePct;

    /** Temperature at or below which respiration and insect activity stay suppressed. */
    @Column(name = "safe_temperature_c", nullable = false, precision = 5, scale = 2)
    private BigDecimal safeTemperatureC;

    /** Temperature above which deterioration accelerates sharply. */
    @Column(name = "critical_temperature_c", nullable = false, precision = 5, scale = 2)
    private BigDecimal criticalTemperatureC;

    /** Regulatory ceiling for total aflatoxin; above this the lot is rejected. */
    @Column(name = "max_aflatoxin_ppb", nullable = false, precision = 8, scale = 2)
    private BigDecimal maxAflatoxinPpb = new BigDecimal("10.00");

    /** Shelf life in days when held at safe moisture and safe temperature. */
    @Column(name = "default_shelf_life_days", nullable = false)
    private Integer defaultShelfLifeDays;

    /** Reference bulk density in kg per hectolitre, used as a grading benchmark. */
    @Column(name = "test_weight_kg_hl", precision = 6, scale = 2)
    private BigDecimal testWeightKgHl;

    @Column(name = "active", nullable = false)
    private boolean active = true;
}
