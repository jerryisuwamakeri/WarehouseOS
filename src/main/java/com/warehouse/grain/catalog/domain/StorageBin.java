package com.warehouse.grain.catalog.domain;

import com.warehouse.grain.common.AuditableEntity;
import com.warehouse.grain.common.exception.BusinessRuleException;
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

/** A physical holding location: a silo, flat store, bunker, or bag stack. */
@Entity
@Table(name = "storage_bins")
@Getter
@Setter
@NoArgsConstructor
public class StorageBin extends AuditableEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "warehouse_id", nullable = false)
    private Warehouse warehouse;

    @Column(name = "code", nullable = false, length = 30)
    private String code;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "bin_type", nullable = false, length = 30)
    private BinType binType;

    @Column(name = "capacity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal capacityKg;

    /**
     * Running total of grain held here. Kept in step with lot quantities by the stock service,
     * which updates both inside one transaction.
     */
    @Column(name = "occupied_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal occupiedKg = BigDecimal.ZERO;

    /** Aerated bins can be cooled actively, which lowers spoilage risk. */
    @Column(name = "aerated", nullable = false)
    private boolean aerated;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private BinStatus status = BinStatus.AVAILABLE;

    public BigDecimal availableCapacityKg() {
        return capacityKg.subtract(occupiedKg).max(BigDecimal.ZERO);
    }

    public BigDecimal utilisationPct() {
        if (capacityKg.signum() == 0) {
            return BigDecimal.ZERO;
        }
        return occupiedKg.multiply(BigDecimal.valueOf(100))
                .divide(capacityKg, 2, java.math.RoundingMode.HALF_UP);
    }

    public boolean canAccept(BigDecimal quantityKg) {
        return status == BinStatus.AVAILABLE && availableCapacityKg().compareTo(quantityKg) >= 0;
    }

    /** Adds to the occupancy total, refusing to exceed capacity. */
    public void addOccupancy(BigDecimal quantityKg) {
        BigDecimal updated = occupiedKg.add(quantityKg);
        if (updated.compareTo(capacityKg) > 0) {
            throw new BusinessRuleException("Bin " + code + " can hold "
                    + availableCapacityKg().toPlainString() + " kg more but "
                    + quantityKg.toPlainString() + " kg was requested");
        }
        this.occupiedKg = updated;
    }

    /** Removes from the occupancy total, clamping at zero to absorb rounding drift. */
    public void removeOccupancy(BigDecimal quantityKg) {
        this.occupiedKg = occupiedKg.subtract(quantityKg).max(BigDecimal.ZERO);
    }
}
