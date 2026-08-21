package com.warehouse.grain.stock.domain;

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
 * One entry in the stock ledger.
 *
 * <p>Append-only and never updated: the current quantity on a lot is a cache of
 * this table's running total. {@code balanceAfterKg} is written at insert time
 * so a lot's balance on any past date can be read back without replaying the
 * whole history.
 */
@Entity
@Table(name = "stock_movements")
@Getter
@Setter
@NoArgsConstructor
public class StockMovement extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "grain_lot_id", nullable = false)
    private GrainLot grainLot;

    @Enumerated(EnumType.STRING)
    @Column(name = "movement_type", nullable = false, length = 30)
    private MovementType movementType;

    /** Signed: positive adds to the lot, negative removes from it. */
    @Column(name = "quantity_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal quantityKg;

    @Column(name = "balance_after_kg", nullable = false, precision = 14, scale = 3)
    private BigDecimal balanceAfterKg;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "from_bin_id")
    private StorageBin fromBin;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "to_bin_id")
    private StorageBin toBin;

    /** Type of the originating document, e.g. {@code DISPATCH_ORDER}. */
    @Column(name = "reference_type", length = 40)
    private String referenceType;

    @Column(name = "reference_id")
    private Long referenceId;

    @Column(name = "reason", length = 500)
    private String reason;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "performed_by", nullable = false, length = 60)
    private String performedBy;

    public boolean isInbound() {
        return quantityKg.signum() > 0;
    }
}
