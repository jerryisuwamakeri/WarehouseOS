package com.warehouse.grain.quality.service;

import com.warehouse.grain.lot.domain.GrainGrade;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Tolerances for each quality grade.
 *
 * <p>Held in configuration rather than code because trade standards differ by
 * market and by contract; a deployment can retune them without a rebuild.
 * Moisture limits are expressed as an allowance <em>above</em> the commodity's
 * safe moisture, so one tier definition works for every grain type.
 */
@ConfigurationProperties(prefix = "app.grading")
@Getter
@Setter
public class GradingProperties {

    /**
     * Tolerances keyed by grade. Evaluated best grade first; a lot takes the
     * first grade whose every tolerance it satisfies, and is rejected if it
     * satisfies none.
     */
    private Map<GrainGrade, Tier> tiers = new LinkedHashMap<>();

    @Getter
    @Setter
    public static class Tier {

        /** Allowance in percentage points above the commodity's safe moisture. */
        private BigDecimal moistureMarginPct = BigDecimal.ZERO;

        private BigDecimal foreignMatterPct = BigDecimal.ZERO;

        private BigDecimal brokenGrainsPct = BigDecimal.ZERO;

        private BigDecimal insectDamagePct = BigDecimal.ZERO;

        private BigDecimal mouldDamagePct = BigDecimal.ZERO;

        private BigDecimal aflatoxinPpb = BigDecimal.ZERO;

        /**
         * Minimum measured test weight as a fraction of the commodity's
         * reference bulk density. Skipped when either value is unknown.
         */
        private BigDecimal testWeightRatio = new BigDecimal("0.90");
    }
}
