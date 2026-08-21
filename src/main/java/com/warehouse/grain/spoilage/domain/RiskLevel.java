package com.warehouse.grain.spoilage.domain;

/**
 * Spoilage risk band derived from the 0-100 composite score.
 *
 * <p>The bands are deliberately coarse: operators act on the band, and the
 * score only breaks ties when ranking lots within a band.
 */
public enum RiskLevel {

    /** Conditions are within safe limits. Routine monitoring only. */
    LOW(0, 24),

    /** Drifting out of safe range. Increase monitoring frequency. */
    MODERATE(25, 49),

    /** Deterioration is likely without intervention. Act within days. */
    HIGH(50, 74),

    /** Loss is imminent. Aerate, dry, or dispatch immediately. */
    CRITICAL(75, 100);

    private final int minScore;
    private final int maxScore;

    RiskLevel(int minScore, int maxScore) {
        this.minScore = minScore;
        this.maxScore = maxScore;
    }

    public int minScore() {
        return minScore;
    }

    public int maxScore() {
        return maxScore;
    }

    public static RiskLevel fromScore(int score) {
        int clamped = Math.max(0, Math.min(100, score));
        for (RiskLevel level : values()) {
            if (clamped <= level.maxScore) {
                return level;
            }
        }
        return CRITICAL;
    }

    /** True when the band warrants an operator alert rather than a log line. */
    public boolean requiresAction() {
        return this == HIGH || this == CRITICAL;
    }
}
