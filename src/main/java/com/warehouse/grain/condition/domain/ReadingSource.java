package com.warehouse.grain.condition.domain;

public enum ReadingSource {
    /** Entered by an operator from a handheld meter. */
    MANUAL,
    /** Pushed by a fixed in-bin probe. */
    SENSOR,
    /** Captured as part of a formal quality inspection. */
    INSPECTION
}
