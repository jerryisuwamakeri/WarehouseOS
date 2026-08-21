package com.warehouse.grain.dispatch.domain;

import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.catalog.domain.Warehouse;
import com.warehouse.grain.common.OwnedAuditableEntity;
import com.warehouse.grain.lot.domain.GrainGrade;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * A customer request for a quantity of one commodity, together with the pick
 * list produced for it.
 *
 * <p>Allocation reserves stock on lots without moving it; dispatch turns those
 * reservations into stock movements. Keeping the two steps apart lets a pick
 * list be reviewed, and released, before anything physically leaves.
 */
@Entity
@Table(name = "dispatch_orders")
@Getter
@Setter
@NoArgsConstructor
public class DispatchOrder extends OwnedAuditableEntity {

    @Column(name = "order_code", nullable = false, length = 40, unique = true)
    private String orderCode;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "grain_type_id", nullable = false)
    private GrainType grainType;

    /** Restricts picking to one site. Null means any warehouse may be used. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "warehouse_id")
    private Warehouse warehouse;

    @Column(name = "customer_name", nullable = false, length = 160)
    private String customerName;

    @Column(name = "requested_quantity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal requestedQuantityKg;

    @Column(name = "allocated_quantity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal allocatedQuantityKg = BigDecimal.ZERO;

    @Column(name = "dispatched_quantity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal dispatchedQuantityKg = BigDecimal.ZERO;

    @Enumerated(EnumType.STRING)
    @Column(name = "picking_strategy", nullable = false, length = 10)
    private PickingStrategy pickingStrategy = PickingStrategy.FEFO;

    /** Lots graded below this are skipped during allocation. Null accepts any graded lot. */
    @Enumerated(EnumType.STRING)
    @Column(name = "minimum_grade", length = 20)
    private GrainGrade minimumGrade;

    @Column(name = "required_by")
    private LocalDate requiredBy;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private DispatchStatus status = DispatchStatus.DRAFT;

    @OneToMany(mappedBy = "dispatchOrder", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("pickSequence asc")
    private List<DispatchAllocation> allocations = new ArrayList<>();

    public BigDecimal outstandingQuantityKg() {
        return requestedQuantityKg.subtract(allocatedQuantityKg).max(BigDecimal.ZERO);
    }

    public boolean isFullyAllocated() {
        return allocatedQuantityKg.compareTo(requestedQuantityKg) >= 0;
    }

    public void addAllocation(DispatchAllocation allocation) {
        allocation.setDispatchOrder(this);
        allocations.add(allocation);
    }

    /** Recomputes the order status from its allocation totals. */
    public void refreshStatus() {
        if (status == DispatchStatus.CANCELLED) {
            return;
        }
        if (dispatchedQuantityKg.signum() > 0) {
            boolean everythingAllocatedHasShipped =
                    dispatchedQuantityKg.compareTo(allocatedQuantityKg) >= 0;
            status = everythingAllocatedHasShipped && isFullyAllocated()
                    ? DispatchStatus.DISPATCHED
                    : DispatchStatus.PARTIALLY_DISPATCHED;
        } else if (isFullyAllocated()) {
            status = DispatchStatus.ALLOCATED;
        } else if (allocatedQuantityKg.signum() > 0) {
            status = DispatchStatus.PARTIALLY_ALLOCATED;
        } else {
            status = DispatchStatus.DRAFT;
        }
    }
}
