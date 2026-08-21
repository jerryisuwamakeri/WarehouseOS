package com.warehouse.grain.spoilage.domain;

public enum AssessmentTrigger {
    /** Ran as part of the scheduled sweep over open lots. */
    SCHEDULED,
    /** Ran because a new condition reading arrived. */
    READING,
    /** Ran because a quality inspection was recorded. */
    INSPECTION,
    /** Ran because someone asked for it explicitly. */
    MANUAL,
    /** Ran because the lot was moved or its quantity changed. */
    MOVEMENT
}
