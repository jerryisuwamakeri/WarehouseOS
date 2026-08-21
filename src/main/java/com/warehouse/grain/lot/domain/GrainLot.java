package com.warehouse.grain.lot.domain;

import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.catalog.domain.StorageBin;
import com.warehouse.grain.catalog.domain.Supplier;
import com.warehouse.grain.catalog.domain.Warehouse;
import com.warehouse.grain.common.OwnedAuditableEntity;
import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.common.exception.InsufficientStockException;
import com.warehouse.grain.spoilage.domain.RiskLevel;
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
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * A traceable quantity of one commodity, received on one date from one
 * supplier, held in one bin.
 *
 * <p>A lot is the unit everything else hangs off: condition readings, quality
 * inspections, spoilage assessments, stock movements, and dispatch allocations
 * all reference a lot. Quantity is only ever changed through the stock service
 * so that every change lands in the movement ledger.
 */
@Entity
@Table(name = "grain_lots")
@Getter
@Setter
@NoArgsConstructor
public class GrainLot extends OwnedAuditableEntity {

    @Column(name = "lot_code", nullable = false, length = 40, unique = true)
    private String lotCode;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "grain_type_id", nullable = false)
    private GrainType grainType;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "storage_bin_id")
    private StorageBin storageBin;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supplier_id")
    private Supplier supplier;

    /** Quantity at intake. Never changes, so shrinkage stays measurable. */
    @Column(name = "received_quantity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal receivedQuantityKg;

    /** Quantity physically on hand right now. */
    @Column(name = "quantity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal quantityKg;

    /** Portion of {@link #quantityKg} committed to dispatch orders. */
    @Column(name = "reserved_quantity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal reservedQuantityKg = BigDecimal.ZERO;

    @Column(name = "harvest_date")
    private LocalDate harvestDate;

    @Column(name = "intake_date", nullable = false)
    private LocalDate intakeDate;

    /** Drives FEFO picking. Recalculated when inspections change the outlook. */
    @Column(name = "expiry_date", nullable = false)
    private LocalDate expiryDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private LotStatus status = LotStatus.IN_QUARANTINE;

    @Enumerated(EnumType.STRING)
    @Column(name = "grade", length = 20)
    private GrainGrade grade = GrainGrade.UNGRADED;

    @Column(name = "current_moisture_pct", precision = 5, scale = 2)
    private BigDecimal currentMoisturePct;

    @Column(name = "current_temperature_c", precision = 5, scale = 2)
    private BigDecimal currentTemperatureC;

    @Column(name = "last_reading_at")
    private Instant lastReadingAt;

    @Column(name = "spoilage_risk_score")
    private Integer spoilageRiskScore;

    @Enumerated(EnumType.STRING)
    @Column(name = "spoilage_risk_level", length = 20)
    private RiskLevel spoilageRiskLevel;

    @Column(name = "last_assessed_at")
    private Instant lastAssessedAt;

    @Column(name = "notes", length = 1000)
    private String notes;

    // -----------------------------------------------------------------
    // Derived state
    // -----------------------------------------------------------------

    /** On-hand quantity not already promised to a dispatch order. */
    public BigDecimal availableQuantityKg() {
        return quantityKg.subtract(reservedQuantityKg).max(BigDecimal.ZERO);
    }

    public long daysInStorage(LocalDate asOf) {
        return ChronoUnit.DAYS.between(intakeDate, asOf);
    }

    public long daysUntilExpiry(LocalDate asOf) {
        return ChronoUnit.DAYS.between(asOf, expiryDate);
    }

    public boolean isExpired(LocalDate asOf) {
        return expiryDate.isBefore(asOf);
    }

    /** Shrinkage against intake weight, as a percentage of the received quantity. */
    public BigDecimal shrinkagePct() {
        if (receivedQuantityKg == null || receivedQuantityKg.signum() == 0) {
            return BigDecimal.ZERO;
        }
        return receivedQuantityKg.subtract(quantityKg)
                .multiply(BigDecimal.valueOf(100))
                .divide(receivedQuantityKg, 2, java.math.RoundingMode.HALF_UP);
    }

    // -----------------------------------------------------------------
    // Reservation
    // -----------------------------------------------------------------

    public void reserve(BigDecimal quantity) {
        if (quantity.signum() <= 0) {
            throw new BusinessRuleException("Reservation quantity must be positive");
        }
        if (availableQuantityKg().compareTo(quantity) < 0) {
            throw new InsufficientStockException(lotCode, quantity, availableQuantityKg());
        }
        this.reservedQuantityKg = reservedQuantityKg.add(quantity);
    }

    /** Frees a reservation, clamping at zero so a double release cannot go negative. */
    public void releaseReservation(BigDecimal quantity) {
        this.reservedQuantityKg = reservedQuantityKg.subtract(quantity).max(BigDecimal.ZERO);
    }

    // -----------------------------------------------------------------
    // Quantity - call only from the stock service, which writes the ledger
    // -----------------------------------------------------------------

    /**
     * Applies a signed quantity change and closes the lot when it empties.
     * Callers are responsible for recording the corresponding movement.
     */
    public void applyQuantityChange(BigDecimal signedQuantity) {
        BigDecimal updated = quantityKg.add(signedQuantity);
        if (updated.signum() < 0) {
            throw new InsufficientStockException(lotCode, signedQuantity.abs(), quantityKg);
        }
        this.quantityKg = updated;
        if (updated.signum() == 0 && !status.isClosed()) {
            this.status = LotStatus.DEPLETED;
        }
    }
}
