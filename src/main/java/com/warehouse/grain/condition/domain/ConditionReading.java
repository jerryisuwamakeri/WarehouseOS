package com.warehouse.grain.condition.domain;

import com.warehouse.grain.catalog.domain.StorageBin;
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
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One moisture/temperature observation for a lot.
 *
 * <p>Append-only. The lot carries a denormalised copy of the most recent
 * values; this table is the history behind them and the basis for trend
 * analysis in the spoilage engine.
 */
@Entity
@Table(name = "condition_readings")
@Getter
@Setter
@NoArgsConstructor
public class ConditionReading extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "grain_lot_id", nullable = false)
    private GrainLot grainLot;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "storage_bin_id")
    private StorageBin storageBin;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "moisture_pct", precision = 5, scale = 2)
    private BigDecimal moisturePct;

    @Column(name = "temperature_c", precision = 5, scale = 2)
    private BigDecimal temperatureC;

    @Column(name = "humidity_pct", precision = 5, scale = 2)
    private BigDecimal humidityPct;

    /** Elevated CO2 in a sealed bin is an early sign of active spoilage. */
    @Column(name = "co2_ppm")
    private Integer co2Ppm;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, length = 20)
    private ReadingSource source = ReadingSource.MANUAL;

    @Column(name = "sensor_ref", length = 60)
    private String sensorRef;

    @Column(name = "recorded_by", length = 60)
    private String recordedBy;
}
