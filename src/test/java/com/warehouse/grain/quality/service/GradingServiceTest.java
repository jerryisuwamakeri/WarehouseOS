package com.warehouse.grain.quality.service;

import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.quality.service.GradingProperties.Tier;
import com.warehouse.grain.quality.service.GradingService.CriterionFailure;
import com.warehouse.grain.quality.service.GradingService.GradingResult;
import com.warehouse.grain.quality.service.GradingService.Measurements;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for the grading rules engine, using the same tier tolerances shipped in
 * {@code application.yml} so the tests track the real configuration.
 */
class GradingServiceTest {

    private GradingService gradingService;
    private GrainType maize;

    @BeforeEach
    void setUp() {
        GradingProperties properties = new GradingProperties();
        properties.setTiers(defaultTiers());
        gradingService = new GradingService(properties);
        maize = maize();
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("tier assignment")
    class Tiers {

        @Test
        @DisplayName("a clean dry sample grades A")
        void cleanSampleGradesA() {
            GradingResult result = gradingService.grade(maize, measurements(
                    "13.0", "0.5", "1.5", "0.2", "0.1", "2.0", "71.0"));

            assertThat(result.grade()).isEqualTo(GrainGrade.A);
            assertThat(result.limitingFactors()).isEmpty();
        }

        @Test
        @DisplayName("a sample one point over the A moisture limit drops to B")
        void slightlyWetDropsToB() {
            GradingResult result = gradingService.grade(maize, measurements(
                    "14.2", "0.5", "1.5", "0.2", "0.1", "2.0", "71.0"));

            assertThat(result.grade()).isEqualTo(GrainGrade.B);
        }

        @Test
        @DisplayName("visible damage drops the sample to C")
        void damageDropsToC() {
            GradingResult result = gradingService.grade(maize, measurements(
                    "13.0", "3.5", "6.0", "2.5", "1.8", "8.0", "66.0"));

            assertThat(result.grade()).isEqualTo(GrainGrade.C);
        }

        @Test
        @DisplayName("a sample outside every tier is rejected")
        void beyondEveryTierIsRejected() {
            GradingResult result = gradingService.grade(maize, measurements(
                    "13.0", "9.0", "15.0", "8.0", "5.0", "15.0", "55.0"));

            assertThat(result.grade()).isEqualTo(GrainGrade.REJECT);
        }

        @Test
        @DisplayName("the worst single measurement decides the grade")
        void worstMeasurementDecides() {
            // Everything is grade-A clean except the mould, which is a C.
            GradingResult result = gradingService.grade(maize, measurements(
                    "13.0", "0.3", "1.0", "0.1", "1.9", "1.0", "72.0"));

            assertThat(result.grade()).isEqualTo(GrainGrade.C);
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("hard limits")
    class HardLimits {

        @Test
        @DisplayName("moisture above the critical level rejects regardless of everything else")
        void aboveCriticalMoistureRejects() {
            GradingResult result = gradingService.grade(maize, measurements(
                    "18.5", "0.1", "0.5", "0.0", "0.0", "0.5", "73.0"));

            assertThat(result.grade()).isEqualTo(GrainGrade.REJECT);
            assertThat(result.limitingFactors())
                    .extracting(CriterionFailure::criterion)
                    .contains("moisturePct");
            assertThat(result.limitingFactors())
                    .anyMatch(failure -> failure.message().contains("must be dried"));
        }

        @Test
        @DisplayName("aflatoxin above the regulatory ceiling rejects regardless of everything else")
        void aboveAflatoxinCeilingRejects() {
            GradingResult result = gradingService.grade(maize, measurements(
                    "12.5", "0.1", "0.5", "0.0", "0.0", "45.0", "73.0"));

            assertThat(result.grade()).isEqualTo(GrainGrade.REJECT);
            assertThat(result.limitingFactors())
                    .anyMatch(failure -> failure.message().contains("not fit for consumption"));
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("explanations")
    class Explanations {

        @Test
        @DisplayName("a downgrade reports what held the sample back, with measured and limit values")
        void reportsLimitingFactors() {
            GradingResult result = gradingService.grade(maize, measurements(
                    "13.0", "0.3", "1.0", "0.1", "0.9", "1.0", "72.0"));

            assertThat(result.grade()).isEqualTo(GrainGrade.B);
            assertThat(result.limitingFactors())
                    .extracting(CriterionFailure::criterion)
                    .contains("mouldDamagePct");

            CriterionFailure mould = result.limitingFactors().stream()
                    .filter(failure -> failure.criterion().equals("mouldDamagePct"))
                    .findFirst().orElseThrow();
            assertThat(mould.measured()).isEqualByComparingTo("0.9");
            assertThat(mould.limit()).isEqualByComparingTo("0.5");
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("unmeasured values")
    class Unmeasured {

        @Test
        @DisplayName("a criterion that was not measured cannot fail its tolerance")
        void nullsAreSkipped() {
            Measurements onlyMoisture = new Measurements(
                    new BigDecimal("13.0"), null, null, null, null, null, null);

            assertThat(gradingService.grade(maize, onlyMoisture).grade()).isEqualTo(GrainGrade.A);
        }

        @Test
        @DisplayName("test weight is skipped when the commodity has no reference density")
        void testWeightNeedsAReference() {
            maize.setTestWeightKgHl(null);

            GradingResult result = gradingService.grade(maize, measurements(
                    "13.0", "0.5", "1.5", "0.2", "0.1", "2.0", "30.0"));

            assertThat(result.grade()).isEqualTo(GrainGrade.A);
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("grade ordering")
    class Ordering {

        @Test
        @DisplayName("meetsAtLeast follows quality, not declaration order")
        void meetsAtLeastRespectsRank() {
            assertThat(GrainGrade.A.meetsAtLeast(GrainGrade.B)).isTrue();
            assertThat(GrainGrade.B.meetsAtLeast(GrainGrade.B)).isTrue();
            assertThat(GrainGrade.C.meetsAtLeast(GrainGrade.B)).isFalse();
            assertThat(GrainGrade.REJECT.meetsAtLeast(GrainGrade.C)).isFalse();
        }

        @Test
        @DisplayName("an ungraded lot never satisfies a minimum grade")
        void ungradedNeverQualifies() {
            assertThat(GrainGrade.UNGRADED.meetsAtLeast(GrainGrade.C)).isFalse();
            assertThat(GrainGrade.UNGRADED.meetsAtLeast(null)).isFalse();
        }

        @Test
        @DisplayName("only A, B, and C may be dispatched")
        void dispatchableGrades() {
            assertThat(GrainGrade.A.isDispatchable()).isTrue();
            assertThat(GrainGrade.B.isDispatchable()).isTrue();
            assertThat(GrainGrade.C.isDispatchable()).isTrue();
            assertThat(GrainGrade.REJECT.isDispatchable()).isFalse();
            assertThat(GrainGrade.UNGRADED.isDispatchable()).isFalse();
        }
    }

    // -----------------------------------------------------------------
    // Fixtures
    // -----------------------------------------------------------------

    private Measurements measurements(String moisture, String foreignMatter, String broken,
                                      String insect, String mould, String aflatoxin,
                                      String testWeight) {
        return new Measurements(
                new BigDecimal(moisture),
                new BigDecimal(foreignMatter),
                new BigDecimal(broken),
                new BigDecimal(insect),
                new BigDecimal(mould),
                new BigDecimal(aflatoxin),
                new BigDecimal(testWeight));
    }

    private GrainType maize() {
        GrainType type = new GrainType();
        type.setCode("MAIZE");
        type.setName("Maize (Corn)");
        type.setSafeMoisturePct(new BigDecimal("13.5"));
        type.setCriticalMoisturePct(new BigDecimal("18.0"));
        type.setSafeTemperatureC(new BigDecimal("20.0"));
        type.setCriticalTemperatureC(new BigDecimal("30.0"));
        type.setMaxAflatoxinPpb(new BigDecimal("10.0"));
        type.setDefaultShelfLifeDays(270);
        type.setTestWeightKgHl(new BigDecimal("72.0"));
        return type;
    }

    /** Mirrors the tiers configured in application.yml. */
    private Map<GrainGrade, Tier> defaultTiers() {
        Map<GrainGrade, Tier> tiers = new LinkedHashMap<>();
        tiers.put(GrainGrade.A, tier("0.0", "1.0", "2.0", "0.5", "0.5", "4.0", "0.97"));
        tiers.put(GrainGrade.B, tier("1.0", "2.0", "4.0", "1.5", "1.0", "10.0", "0.94"));
        tiers.put(GrainGrade.C, tier("2.5", "4.0", "7.0", "3.0", "2.0", "20.0", "0.90"));
        return tiers;
    }

    private Tier tier(String moistureMargin, String foreignMatter, String broken, String insect,
                      String mould, String aflatoxin, String testWeightRatio) {
        Tier tier = new Tier();
        tier.setMoistureMarginPct(new BigDecimal(moistureMargin));
        tier.setForeignMatterPct(new BigDecimal(foreignMatter));
        tier.setBrokenGrainsPct(new BigDecimal(broken));
        tier.setInsectDamagePct(new BigDecimal(insect));
        tier.setMouldDamagePct(new BigDecimal(mould));
        tier.setAflatoxinPpb(new BigDecimal(aflatoxin));
        tier.setTestWeightRatio(new BigDecimal(testWeightRatio));
        return tier;
    }
}
