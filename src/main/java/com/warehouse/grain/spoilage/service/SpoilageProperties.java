package com.warehouse.grain.spoilage.service;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

/**
 * Tuning constants for the spoilage risk model.
 *
 * <p>The defaults encode two long-standing rules of thumb for stored grain:
 * safe storage time roughly halves for each percentage point of moisture above
 * the safe level, and roughly halves again for each 5 degrees Celsius above the
 * safe temperature. Both are approximations, and a site with its own storage
 * trial data should override them.
 */
@ConfigurationProperties(prefix = "app.spoilage")
@Getter
@Setter
public class SpoilageProperties {

    /** Percentage points of moisture above safe that halve the allowable storage time. */
    private BigDecimal moistureHalvingPoints = new BigDecimal("1.0");

    /** Degrees Celsius above safe that halve the allowable storage time. */
    private BigDecimal temperatureHalvingDegrees = new BigDecimal("5.0");

    /**
     * Ceiling on the credit given to grain held below its safe moisture and
     * temperature, as a multiple of the commodity's baseline shelf life.
     * Cold, dry grain keeps longer, but not indefinitely.
     */
    private BigDecimal maxShelfLifeExtensionFactor = new BigDecimal("1.5");

    /** A reading older than this no longer counts as describing the lot now. */
    private int readingFreshnessDays = 14;

    /** Risk fraction applied to a factor whose measurement is stale. */
    private double stalePenaltyRatio = 0.40;

    /** Risk fraction applied to a factor that has never been measured. */
    private double unmeasuredPenaltyRatio = 0.50;

    /** Risk fraction applied to the quality factor when a lot has no inspection. */
    private double uninspectedPenaltyRatio = 0.50;

    /** Number of recent readings used to establish the moisture trend. */
    private int trendWindowSize = 5;

    /** Rise in moisture per week that counts as a fully adverse trend. */
    private BigDecimal trendAlertPctPerWeek = new BigDecimal("0.5");

    /** Mould damage that saturates the quality factor. */
    private BigDecimal referenceMouldDamagePct = new BigDecimal("2.0");

    /** Insect damage that saturates the quality factor. */
    private BigDecimal referenceInsectDamagePct = new BigDecimal("3.0");

    /** How many lots the scheduled sweep re-assesses per run. */
    private int sweepBatchSize = 200;

    /** Whether the scheduled sweep runs at all. */
    private boolean sweepEnabled = true;
}
