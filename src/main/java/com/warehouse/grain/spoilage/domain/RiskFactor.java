package com.warehouse.grain.spoilage.domain;

/**
 * The independently weighted inputs to the spoilage score. Weights sum to 100
 * so that a factor's contribution reads directly as points out of the total.
 */
public enum RiskFactor {

    /** How far current moisture sits above the safe level for the commodity. */
    MOISTURE("Moisture level", 30),

    /** How far current temperature sits above the safe level. */
    TEMPERATURE("Temperature", 20),

    /** Days in storage against the allowable storage time for current conditions. */
    STORAGE_LIFE("Storage life consumed", 25),

    /** Mould, insect damage, and aflatoxin from the most recent inspection. */
    QUALITY("Quality indicators", 15),

    /** Direction of travel of moisture across recent readings. */
    MOISTURE_TREND("Moisture trend", 7),

    /** Whether the holding bin can be actively cooled. */
    STORAGE_CONDITIONS("Storage conditions", 3);

    private final String label;
    private final int weight;

    RiskFactor(String label, int weight) {
        this.label = label;
        this.weight = weight;
    }

    public String label() {
        return label;
    }

    public int weight() {
        return weight;
    }
}
