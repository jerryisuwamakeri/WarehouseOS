package com.warehouse.grain.stock.domain;

public enum MovementType {

    /** Goods received into a new lot. */
    INTAKE(true),

    /** Lot or part of a lot moved between bins. Net quantity change is zero. */
    TRANSFER(false),

    /** Quantity split out of this lot into a new child lot. */
    SPLIT_OUT(false),

    /** Quantity received by a child lot created from a split. */
    SPLIT_IN(true),

    /** Shipped against a dispatch order. */
    DISPATCH(false),

    /** Manual correction after a stock count. Can go either way. */
    ADJUSTMENT(true),

    /** Weight lost to drying, handling, or settling. */
    SHRINKAGE(false),

    /** Written off as unfit. */
    DISPOSAL(false);

    private final boolean canIncrease;

    MovementType(boolean canIncrease) {
        this.canIncrease = canIncrease;
    }

    /** True when this movement type is allowed to add stock to a lot. */
    public boolean canIncrease() {
        return canIncrease;
    }
}
