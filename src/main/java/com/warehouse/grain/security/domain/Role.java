package com.warehouse.grain.security.domain;

/**
 * Application roles. Persisted by name without the {@code ROLE_} prefix;
 * the prefix is added when building Spring Security authorities so that
 * {@code hasRole(...)} expressions read naturally.
 */
public enum Role {

    /** Full access, including user and reference-data administration. */
    ADMIN,

    /** Runs the warehouse: intake, transfers, adjustments, dispatch, disposal. */
    WAREHOUSE_MANAGER,

    /** Records inspections and condition readings, assigns and overrides grades. */
    QUALITY_INSPECTOR,

    /** Day-to-day floor staff: records readings, reads inventory. */
    OPERATOR;

    public String authority() {
        return "ROLE_" + name();
    }
}
