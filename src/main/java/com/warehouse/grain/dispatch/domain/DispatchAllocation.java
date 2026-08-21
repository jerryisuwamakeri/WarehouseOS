package com.warehouse.grain.dispatch.domain;

import com.warehouse.grain.common.AuditableEntity;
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

/** One line of a pick list: how much of one lot is committed to one order. */
@Entity
@Table(name = "dispatch_allocations")
@Getter
@Setter
@NoArgsConstructor
public class DispatchAllocation extends AuditableEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "dispatch_order_id", nullable = false)
    private DispatchOrder dispatchOrder;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "grain_lot_id", nullable = false)
    private GrainLot grainLot;

    @Column(name = "allocated_quantity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal allocatedQuantityKg;

    @Column(name = "dispatched_quantity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal dispatchedQuantityKg = BigDecimal.ZERO;

    /** Order in which the strategy said to pick this lot, starting at 1. */
    @Column(name = "pick_sequence", nullable = false)
    private int pickSequence;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private AllocationStatus status = AllocationStatus.RESERVED;

    /** Reserved quantity still awaiting shipment. */
    public BigDecimal outstandingQuantityKg() {
        return allocatedQuantityKg.subtract(dispatchedQuantityKg).max(BigDecimal.ZERO);
    }

    public void refreshStatus() {
        if (status == AllocationStatus.RELEASED) {
            return;
        }
        if (dispatchedQuantityKg.compareTo(allocatedQuantityKg) >= 0) {
            status = AllocationStatus.DISPATCHED;
        } else if (dispatchedQuantityKg.signum() > 0) {
            status = AllocationStatus.PARTIALLY_DISPATCHED;
        } else {
            status = AllocationStatus.RESERVED;
        }
    }
}
