package com.warehouse.grain.spoilage.service;

import com.warehouse.grain.catalog.domain.BinType;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.spoilage.domain.RiskFactor;
import com.warehouse.grain.spoilage.domain.RiskLevel;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine.FactorContribution;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine.MoisturePoint;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine.RiskEvaluation;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine.RiskInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Tests for the spoilage model.
 *
 * <p>The engine is deliberately free of persistence, so every case here is a
 * plain function call with an explicit "today" and "now".
 */
class SpoilageRiskEngineTest {

    /** Maize thresholds, matching the seeded reference data. */
    private static final BigDecimal SAFE_MOISTURE = new BigDecimal("13.5");
    private static final BigDecimal CRITICAL_MOISTURE = new BigDecimal("18.0");
    private static final BigDecimal SAFE_TEMPERATURE = new BigDecimal("20.0");
    private static final BigDecimal CRITICAL_TEMPERATURE = new BigDecimal("30.0");
    private static final int SHELF_LIFE_DAYS = 270;

    private static final LocalDate TODAY = LocalDate.of(2026, 8, 21);
    private static final Instant NOW = TODAY.atStartOfDay(java.time.ZoneOffset.UTC).toInstant();

    private SpoilageRiskEngine engine;
    private SpoilageProperties properties;

    @BeforeEach
    void setUp() {
        properties = new SpoilageProperties();
        engine = new SpoilageRiskEngine(properties);
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("allowable storage time")
    class AllowableStorageTime {

        @Test
        @DisplayName("grain at exactly the safe thresholds keeps its full shelf life")
        void atSafeThresholds() {
            int days = engine.allowableStorageDays(
                    input(SAFE_MOISTURE, SAFE_TEMPERATURE, TODAY, TODAY.plusDays(270)));

            assertThat(days).isEqualTo(SHELF_LIFE_DAYS);
        }

        @Test
        @DisplayName("each point of moisture above safe halves the allowable time")
        void moistureHalving() {
            int atSafe = engine.allowableStorageDays(
                    input(SAFE_MOISTURE, SAFE_TEMPERATURE, TODAY, null));
            int onePointWetter = engine.allowableStorageDays(
                    input(SAFE_MOISTURE.add(BigDecimal.ONE), SAFE_TEMPERATURE, TODAY, null));
            int twoPointsWetter = engine.allowableStorageDays(
                    input(SAFE_MOISTURE.add(new BigDecimal("2")), SAFE_TEMPERATURE, TODAY, null));

            assertThat(onePointWetter).isCloseTo(atSafe / 2, within(1));
            assertThat(twoPointsWetter).isCloseTo(atSafe / 4, within(1));
        }

        @Test
        @DisplayName("each 5 degrees above safe halves the allowable time")
        void temperatureHalving() {
            int atSafe = engine.allowableStorageDays(
                    input(SAFE_MOISTURE, SAFE_TEMPERATURE, TODAY, null));
            int fiveWarmer = engine.allowableStorageDays(
                    input(SAFE_MOISTURE, SAFE_TEMPERATURE.add(new BigDecimal("5")), TODAY, null));

            assertThat(fiveWarmer).isCloseTo(atSafe / 2, within(1));
        }

        @Test
        @DisplayName("moisture and temperature penalties compound")
        void penaltiesCompound() {
            int both = engine.allowableStorageDays(input(
                    SAFE_MOISTURE.add(BigDecimal.ONE),
                    SAFE_TEMPERATURE.add(new BigDecimal("5")), TODAY, null));

            // One halving for moisture, another for temperature: a quarter.
            assertThat(both).isCloseTo(SHELF_LIFE_DAYS / 4, within(2));
        }

        @Test
        @DisplayName("cold dry grain earns extra time, but only up to the configured ceiling")
        void extensionIsCapped() {
            int veryDryAndCold = engine.allowableStorageDays(input(
                    new BigDecimal("9.0"), new BigDecimal("2.0"), TODAY, null));

            int ceiling = (int) Math.round(SHELF_LIFE_DAYS
                    * properties.getMaxShelfLifeExtensionFactor().doubleValue());
            assertThat(veryDryAndCold).isEqualTo(ceiling);
        }

        @Test
        @DisplayName("unmeasured condition falls back to the flat shelf life")
        void unmeasuredFallsBack() {
            int days = engine.allowableStorageDays(input(null, null, TODAY, null));

            assertThat(days).isEqualTo(SHELF_LIFE_DAYS);
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("scoring")
    class Scoring {

        @Test
        @DisplayName("freshly measured grain in good condition scores LOW")
        void goodConditionScoresLow() {
            RiskEvaluation result = engine.evaluate(fullInput(
                    new BigDecimal("12.8"), new BigDecimal("17.0"), NOW,
                    TODAY.minusDays(10), TODAY.plusDays(300), GrainGrade.A,
                    true, BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("1.0"),
                    List.of(), BinType.SILO, true), TODAY, NOW);

            assertThat(result.riskLevel()).isEqualTo(RiskLevel.LOW);
            assertThat(result.score()).isLessThan(25);
            assertThat(result.recommendedAction()).contains("No action needed");
        }

        @Test
        @DisplayName("moisture above critical drives the moisture factor to its full weight")
        void moistureAboveCriticalSaturates() {
            RiskEvaluation result = engine.evaluate(fullInput(
                    new BigDecimal("19.0"), SAFE_TEMPERATURE, NOW,
                    TODAY.minusDays(1), TODAY.plusDays(30), GrainGrade.C,
                    true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.of(), BinType.SILO, true), TODAY, NOW);

            assertThat(factor(result, RiskFactor.MOISTURE).points())
                    .isEqualTo(RiskFactor.MOISTURE.weight());
        }

        @Test
        @DisplayName("a lot past its expiry date saturates the storage-life factor")
        void expiredSaturatesStorageLife() {
            RiskEvaluation result = engine.evaluate(fullInput(
                    SAFE_MOISTURE, SAFE_TEMPERATURE, NOW,
                    TODAY.minusDays(400), TODAY.minusDays(5), GrainGrade.B,
                    true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.of(), BinType.SILO, true), TODAY, NOW);

            FactorContribution storageLife = factor(result, RiskFactor.STORAGE_LIFE);
            assertThat(storageLife.points()).isEqualTo(RiskFactor.STORAGE_LIFE.weight());
            assertThat(storageLife.detail()).contains("expiry");
        }

        @Test
        @DisplayName("wet, hot, mouldy grain in an open bunker scores CRITICAL")
        void worstCaseScoresCritical() {
            RiskEvaluation result = engine.evaluate(fullInput(
                    new BigDecimal("19.5"), new BigDecimal("33.0"), NOW,
                    TODAY.minusDays(200), TODAY.minusDays(20), GrainGrade.REJECT,
                    true, new BigDecimal("6.0"), new BigDecimal("8.0"), new BigDecimal("40.0"),
                    List.of(), BinType.BUNKER, false), TODAY, NOW);

            assertThat(result.riskLevel()).isEqualTo(RiskLevel.CRITICAL);
            assertThat(result.score()).isGreaterThanOrEqualTo(75);
        }

        @Test
        @DisplayName("score never leaves the 0-100 range")
        void scoreIsBounded() {
            RiskEvaluation worst = engine.evaluate(fullInput(
                    new BigDecimal("40.0"), new BigDecimal("60.0"), NOW,
                    TODAY.minusDays(2000), TODAY.minusDays(500), GrainGrade.REJECT,
                    true, new BigDecimal("50"), new BigDecimal("50"), new BigDecimal("500"),
                    List.of(), BinType.BUNKER, false), TODAY, NOW);

            assertThat(worst.score()).isBetween(0, 100);
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("missing and stale data")
    class MissingData {

        @Test
        @DisplayName("a lot that has never been measured is penalised, not assumed sound")
        void unmeasuredIsPenalised() {
            RiskEvaluation result = engine.evaluate(fullInput(
                    null, null, null,
                    TODAY.minusDays(10), TODAY.plusDays(200), GrainGrade.UNGRADED,
                    false, null, null, null,
                    List.of(), BinType.SILO, true), TODAY, NOW);

            assertThat(factor(result, RiskFactor.MOISTURE).points()).isGreaterThan(0);
            assertThat(factor(result, RiskFactor.MOISTURE).detail()).contains("never been measured");
            assertThat(factor(result, RiskFactor.QUALITY).detail()).contains("never been formally inspected");
        }

        @Test
        @DisplayName("a stale reading cannot score better than the stale penalty")
        void staleReadingIsFloored() {
            Instant old = NOW.minus(properties.getReadingFreshnessDays() + 30, ChronoUnit.DAYS);

            RiskEvaluation result = engine.evaluate(fullInput(
                    new BigDecimal("12.0"), new BigDecimal("15.0"), old,
                    TODAY.minusDays(60), TODAY.plusDays(200), GrainGrade.A,
                    true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.of(), BinType.SILO, true), TODAY, NOW);

            FactorContribution moisture = factor(result, RiskFactor.MOISTURE);
            assertThat(moisture.ratio()).isGreaterThanOrEqualTo(properties.getStalePenaltyRatio());
            assertThat(moisture.detail()).contains("days old");
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("moisture trend")
    class Trend {

        @Test
        @DisplayName("rising moisture contributes to the score")
        void risingMoistureCounts() {
            List<MoisturePoint> rising = List.of(
                    new MoisturePoint(NOW.minus(21, ChronoUnit.DAYS), new BigDecimal("13.0")),
                    new MoisturePoint(NOW.minus(14, ChronoUnit.DAYS), new BigDecimal("13.4")),
                    new MoisturePoint(NOW.minus(7, ChronoUnit.DAYS), new BigDecimal("13.9")),
                    new MoisturePoint(NOW, new BigDecimal("14.5")));

            RiskEvaluation result = engine.evaluate(fullInput(
                    new BigDecimal("14.5"), SAFE_TEMPERATURE, NOW,
                    TODAY.minusDays(21), TODAY.plusDays(100), GrainGrade.B,
                    true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    rising, BinType.SILO, true), TODAY, NOW);

            FactorContribution trend = factor(result, RiskFactor.MOISTURE_TREND);
            assertThat(trend.points()).isGreaterThan(0);
            assertThat(trend.detail()).contains("rising");
        }

        @Test
        @DisplayName("falling moisture contributes nothing")
        void fallingMoistureIsFree() {
            List<MoisturePoint> falling = List.of(
                    new MoisturePoint(NOW.minus(14, ChronoUnit.DAYS), new BigDecimal("15.0")),
                    new MoisturePoint(NOW, new BigDecimal("13.2")));

            RiskEvaluation result = engine.evaluate(fullInput(
                    new BigDecimal("13.2"), SAFE_TEMPERATURE, NOW,
                    TODAY.minusDays(14), TODAY.plusDays(200), GrainGrade.A,
                    true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    falling, BinType.SILO, true), TODAY, NOW);

            assertThat(factor(result, RiskFactor.MOISTURE_TREND).points()).isZero();
        }

        @Test
        @DisplayName("a single reading is not enough to claim a trend")
        void singleReadingGivesNoTrend() {
            RiskEvaluation result = engine.evaluate(fullInput(
                    new BigDecimal("13.2"), SAFE_TEMPERATURE, NOW,
                    TODAY.minusDays(5), TODAY.plusDays(200), GrainGrade.A,
                    true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.of(new MoisturePoint(NOW, new BigDecimal("13.2"))),
                    BinType.SILO, true), TODAY, NOW);

            FactorContribution trend = factor(result, RiskFactor.MOISTURE_TREND);
            assertThat(trend.points()).isZero();
            assertThat(trend.detail()).contains("Not enough readings");
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("storage conditions and weighting")
    class StorageConditions {

        @Test
        @DisplayName("an aerated bin costs nothing; an open bunker costs the full weight")
        void aerationMatters() {
            RiskEvaluation aerated = engine.evaluate(fullInput(
                    SAFE_MOISTURE, SAFE_TEMPERATURE, NOW, TODAY.minusDays(10),
                    TODAY.plusDays(200), GrainGrade.A, true,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.of(), BinType.SILO, true), TODAY, NOW);

            RiskEvaluation bunker = engine.evaluate(fullInput(
                    SAFE_MOISTURE, SAFE_TEMPERATURE, NOW, TODAY.minusDays(10),
                    TODAY.plusDays(200), GrainGrade.A, true,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.of(), BinType.BUNKER, false), TODAY, NOW);

            assertThat(factor(aerated, RiskFactor.STORAGE_CONDITIONS).points()).isZero();
            assertThat(factor(bunker, RiskFactor.STORAGE_CONDITIONS).points())
                    .isEqualTo(RiskFactor.STORAGE_CONDITIONS.weight());
        }

        @Test
        @DisplayName("a lot with no bin assigned is treated as fully exposed")
        void noBinIsWorstCase() {
            RiskEvaluation result = engine.evaluate(fullInput(
                    SAFE_MOISTURE, SAFE_TEMPERATURE, NOW, TODAY.minusDays(10),
                    TODAY.plusDays(200), GrainGrade.A, true,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.of(), null, false), TODAY, NOW);

            assertThat(factor(result, RiskFactor.STORAGE_CONDITIONS).detail())
                    .contains("not assigned to a storage bin");
        }

        @Test
        @DisplayName("factor weights sum to 100, so points read as a percentage")
        void weightsSumToOneHundred() {
            int total = 0;
            for (RiskFactor factor : RiskFactor.values()) {
                total += factor.weight();
            }
            assertThat(total).isEqualTo(100);
        }

        @Test
        @DisplayName("every factor is reported, including the ones scoring zero")
        void allFactorsAreExplained() {
            RiskEvaluation result = engine.evaluate(fullInput(
                    SAFE_MOISTURE, SAFE_TEMPERATURE, NOW, TODAY.minusDays(10),
                    TODAY.plusDays(200), GrainGrade.A, true,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.of(), BinType.SILO, true), TODAY, NOW);

            assertThat(result.factors()).hasSize(RiskFactor.values().length);
            assertThat(result.factors()).allSatisfy(contribution ->
                    assertThat(contribution.detail()).isNotBlank());
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("risk bands")
    class Bands {

        @Test
        @DisplayName("band boundaries are contiguous and cover 0 to 100")
        void bandsCoverTheRange() {
            assertThat(RiskLevel.fromScore(0)).isEqualTo(RiskLevel.LOW);
            assertThat(RiskLevel.fromScore(24)).isEqualTo(RiskLevel.LOW);
            assertThat(RiskLevel.fromScore(25)).isEqualTo(RiskLevel.MODERATE);
            assertThat(RiskLevel.fromScore(49)).isEqualTo(RiskLevel.MODERATE);
            assertThat(RiskLevel.fromScore(50)).isEqualTo(RiskLevel.HIGH);
            assertThat(RiskLevel.fromScore(74)).isEqualTo(RiskLevel.HIGH);
            assertThat(RiskLevel.fromScore(75)).isEqualTo(RiskLevel.CRITICAL);
            assertThat(RiskLevel.fromScore(100)).isEqualTo(RiskLevel.CRITICAL);
        }

        @Test
        @DisplayName("out-of-range scores are clamped rather than rejected")
        void outOfRangeIsClamped() {
            assertThat(RiskLevel.fromScore(-10)).isEqualTo(RiskLevel.LOW);
            assertThat(RiskLevel.fromScore(500)).isEqualTo(RiskLevel.CRITICAL);
        }

        @Test
        @DisplayName("only HIGH and CRITICAL call for action")
        void actionBands() {
            assertThat(RiskLevel.LOW.requiresAction()).isFalse();
            assertThat(RiskLevel.MODERATE.requiresAction()).isFalse();
            assertThat(RiskLevel.HIGH.requiresAction()).isTrue();
            assertThat(RiskLevel.CRITICAL.requiresAction()).isTrue();
        }
    }

    // -----------------------------------------------------------------
    // Fixtures
    // -----------------------------------------------------------------

    private RiskInput input(BigDecimal moisture, BigDecimal temperature,
                            LocalDate intakeDate, LocalDate expiryDate) {
        return fullInput(moisture, temperature, NOW, intakeDate, expiryDate,
                GrainGrade.A, true, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                List.of(), BinType.SILO, true);
    }

    private RiskInput fullInput(BigDecimal moisture, BigDecimal temperature, Instant lastReadingAt,
                                LocalDate intakeDate, LocalDate expiryDate, GrainGrade grade,
                                boolean hasInspection, BigDecimal mould, BigDecimal insect,
                                BigDecimal aflatoxin, List<MoisturePoint> trend,
                                BinType binType, boolean aerated) {
        return new RiskInput(
                "TEST-LOT-001",
                moisture, temperature, lastReadingAt,
                SAFE_MOISTURE, CRITICAL_MOISTURE, SAFE_TEMPERATURE, CRITICAL_TEMPERATURE,
                SHELF_LIFE_DAYS,
                intakeDate, expiryDate, grade, hasInspection,
                mould, insect, aflatoxin, new BigDecimal("10.0"),
                trend, binType, aerated);
    }

    private FactorContribution factor(RiskEvaluation evaluation, RiskFactor factor) {
        return evaluation.factors().stream()
                .filter(contribution -> contribution.factor() == factor)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Factor not reported: " + factor));
    }
}
