package com.warehouse.grain.quality.domain;

public enum InspectionType {
    /** Performed at the weighbridge before the lot is accepted. */
    INTAKE,
    /** Scheduled re-check while the lot sits in storage. */
    PERIODIC,
    /** Triggered by a risk alert or a visible problem. */
    FOR_CAUSE,
    /** Final check immediately before dispatch. */
    PRE_DISPATCH
}
