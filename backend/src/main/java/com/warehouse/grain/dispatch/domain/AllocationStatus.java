package com.warehouse.grain.dispatch.domain;

public enum AllocationStatus {
    /** Stock is held on the lot but has not left the warehouse. */
    RESERVED,
    /** Part of the reserved quantity has shipped. */
    PARTIALLY_DISPATCHED,
    /** Fully shipped. */
    DISPATCHED,
    /** Reservation given back to the lot without shipping. */
    RELEASED
}
