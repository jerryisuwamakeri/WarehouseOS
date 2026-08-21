package com.warehouse.grain.catalog.domain;

public enum BinType {
    /** Vertical steel or concrete silo, usually with aeration. */
    SILO,
    /** Horizontal warehouse floor storage. */
    FLAT_STORE,
    /** Outdoor bunker, most exposed to ambient conditions. */
    BUNKER,
    /** Bagged grain stacked on pallets. */
    BAG_STACK
}
