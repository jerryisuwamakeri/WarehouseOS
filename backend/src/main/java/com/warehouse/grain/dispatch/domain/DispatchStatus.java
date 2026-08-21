package com.warehouse.grain.dispatch.domain;

public enum DispatchStatus {

    /** Created but no stock committed yet. */
    DRAFT,

    /** Some stock reserved, but less than the requested quantity. */
    PARTIALLY_ALLOCATED,

    /** The full requested quantity is reserved. */
    ALLOCATED,

    /** Some reserved stock has shipped. */
    PARTIALLY_DISPATCHED,

    /** Everything allocated has shipped. */
    DISPATCHED,

    /** Abandoned; all reservations released. */
    CANCELLED;

    public boolean isOpen() {
        return this != DISPATCHED && this != CANCELLED;
    }

    /** Allocation may only be run or re-run while the order is in these states. */
    public boolean allowsAllocation() {
        return this == DRAFT || this == PARTIALLY_ALLOCATED;
    }
}
