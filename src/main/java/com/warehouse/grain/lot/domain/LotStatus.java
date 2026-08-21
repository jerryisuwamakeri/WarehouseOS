package com.warehouse.grain.lot.domain;

public enum LotStatus {

    /** Received but not yet cleared by inspection; cannot be picked. */
    IN_QUARANTINE,

    /** Cleared and pickable. */
    AVAILABLE,

    /** Frozen pending a decision, typically after a failed re-inspection. */
    ON_HOLD,

    /** Fully dispatched; quantity is zero. */
    DEPLETED,

    /** Written off and removed from stock. */
    DISPOSED;

    /** Only lots in this state may be allocated to a dispatch order. */
    public boolean isPickable() {
        return this == AVAILABLE;
    }

    /** Terminal states no longer participate in inventory or risk sweeps. */
    public boolean isClosed() {
        return this == DEPLETED || this == DISPOSED;
    }
}
