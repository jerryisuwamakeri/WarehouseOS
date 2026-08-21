package com.warehouse.grain.catalog.domain;

public enum BinStatus {
    /** Accepting grain. */
    AVAILABLE,
    /** Holding grain that failed inspection; nothing may be picked from here. */
    QUARANTINE,
    /** Out of service for cleaning, fumigation, or repair. */
    MAINTENANCE,
    /** Retired from use. */
    DECOMMISSIONED
}
