package com.warehouse.grain.spoilage.service;

import com.warehouse.grain.catalog.domain.BinType;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.spoilage.domain.RiskFactor;
import com.warehouse.grain.spoilage.domain.RiskLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Scores how likely a lot is to spoil, and explains the score.
 *
 * <p>Six weighted factors contribute points out of 100. Each produces a
 * fraction between 0 (nothing wrong) and 1 (as bad as this factor gets), which
 * is multiplied by the factor's weight. Nothing here touches the database, so
 * the model can be exercised directly in unit tests.
 *
 * <p>Central to the model is <em>allowable storage time</em>: how long the lot
 * could safely be held at its current moisture and temperature. Days already in
 * store are measured against that, not against a fixed shelf life, so a wet lot
 * received last week can rank as riskier than a dry lot received last season.
 *
 * <p>Missing measurements are penalised rather than ignored. A lot nobody has
 * checked is genuinely riskier than one measured and found sound, and treating
 * absent data as "fine" would hide exactly the lots that need attention.
 */
@Service
@RequiredArgsConstructor
public class SpoilageRiskEngine {

    private final SpoilageProperties properties;

    public RiskEvaluation evaluate(RiskInput input, LocalDate today, Instant now) {
        int allowableStorageDays = allowableStorageDays(input);

        List<FactorContribution> factors = new ArrayList<>();
        factors.add(moistureFactor(input, now));
        factors.add(temperatureFactor(input, now));
        factors.add(storageLifeFactor(input, today, allowableStorageDays));
        factors.add(qualityFactor(input));
        factors.add(moistureTrendFactor(input));
        factors.add(storageConditionFactor(input));

        double total = factors.stream().mapToDouble(FactorContribution::points).sum();
        int score = (int) Math.round(Math.max(0, Math.min(100, total)));
        RiskLevel level = RiskLevel.fromScore(score);

        return new RiskEvaluation(
                score,
                level,
                factors,
                allowableStorageDays,
                recommendAction(level, factors, input, allowableStorageDays));
    }

    // -----------------------------------------------------------------
    // Allowable storage time
    // -----------------------------------------------------------------

    /**
     * Days the lot can still be held at its present conditions.
     *
     * <p>Starts from the commodity's baseline shelf life and halves it once per
     * configured step of excess moisture, then again per step of excess
     * temperature. Grain held below both safe levels earns extra time, capped
     * by {@code maxShelfLifeExtensionFactor}.
     */
    public int allowableStorageDays(RiskInput input) {
        double baseline = input.shelfLifeDays();

        double moistureExcess = excess(input.moisturePct(), input.safeMoisturePct());
        double temperatureExcess = excess(input.temperatureC(), input.safeTemperatureC());

        double moistureStep = properties.getMoistureHalvingPoints().doubleValue();
        double temperatureStep = properties.getTemperatureHalvingDegrees().doubleValue();

        double adjusted = baseline
                * Math.pow(2, -moistureExcess / moistureStep)
                * Math.pow(2, -temperatureExcess / temperatureStep);

        double ceiling = baseline * properties.getMaxShelfLifeExtensionFactor().doubleValue();
        return (int) Math.round(Math.max(0, Math.min(adjusted, ceiling)));
    }

    /** Signed distance above a safe level; negative when comfortably below it. */
    private double excess(BigDecimal measured, BigDecimal safeLevel) {
        if (measured == null) {
            // No measurement means no credit for good conditions, but the
            // dedicated unmeasured penalty carries the risk itself.
            return 0;
        }
        return measured.subtract(safeLevel).doubleValue();
    }

    // -----------------------------------------------------------------
    // Factors
    // -----------------------------------------------------------------

    private FactorContribution moistureFactor(RiskInput input, Instant now) {
        RiskFactor factor = RiskFactor.MOISTURE;

        if (input.moisturePct() == null) {
            return contribution(factor, properties.getUnmeasuredPenaltyRatio(),
                    "Moisture has never been measured for this lot");
        }

        double ratio = bandPosition(input.moisturePct(),
                input.safeMoisturePct(), input.criticalMoisturePct());
        String detail = "Moisture %s%% against a safe level of %s%% and critical level of %s%%"
                .formatted(input.moisturePct().toPlainString(),
                        input.safeMoisturePct().toPlainString(),
                        input.criticalMoisturePct().toPlainString());

        if (isStale(input.lastReadingAt(), now)) {
            ratio = Math.max(ratio, properties.getStalePenaltyRatio());
            detail += "; last reading is more than " + properties.getReadingFreshnessDays() + " days old";
        }
        return contribution(factor, ratio, detail);
    }

    private FactorContribution temperatureFactor(RiskInput input, Instant now) {
        RiskFactor factor = RiskFactor.TEMPERATURE;

        if (input.temperatureC() == null) {
            return contribution(factor, properties.getUnmeasuredPenaltyRatio(),
                    "Temperature has never been measured for this lot");
        }

        double ratio = bandPosition(input.temperatureC(),
                input.safeTemperatureC(), input.criticalTemperatureC());
        String detail = "Temperature %s C against a safe level of %s C and critical level of %s C"
                .formatted(input.temperatureC().toPlainString(),
                        input.safeTemperatureC().toPlainString(),
                        input.criticalTemperatureC().toPlainString());

        if (isStale(input.lastReadingAt(), now)) {
            ratio = Math.max(ratio, properties.getStalePenaltyRatio());
            detail += "; last reading is more than " + properties.getReadingFreshnessDays() + " days old";
        }
        return contribution(factor, ratio, detail);
    }

    private FactorContribution storageLifeFactor(RiskInput input, LocalDate today, int allowableDays) {
        RiskFactor factor = RiskFactor.STORAGE_LIFE;
        long daysStored = ChronoUnit.DAYS.between(input.intakeDate(), today);

        if (input.expiryDate() != null && input.expiryDate().isBefore(today)) {
            return contribution(factor, 1.0,
                    "Lot passed its expiry date of " + input.expiryDate() + " and must be re-inspected");
        }
        if (allowableDays <= 0) {
            return contribution(factor, 1.0,
                    "Current conditions leave no safe storage time");
        }

        double consumed = (double) daysStored / allowableDays;
        String detail = "%d days in store against %d days allowable at current conditions"
                .formatted(daysStored, allowableDays);
        return contribution(factor, clamp(consumed), detail);
    }

    private FactorContribution qualityFactor(RiskInput input) {
        RiskFactor factor = RiskFactor.QUALITY;

        if (!input.hasInspection()) {
            return contribution(factor, properties.getUninspectedPenaltyRatio(),
                    "Lot has never been formally inspected");
        }

        // The worst single indicator drives the factor: heavy mould is not
        // offset by clean insect counts.
        double mould = ratioAgainst(input.mouldDamagePct(), properties.getReferenceMouldDamagePct());
        double insect = ratioAgainst(input.insectDamagePct(), properties.getReferenceInsectDamagePct());
        double aflatoxin = ratioAgainst(input.aflatoxinPpb(), input.maxAflatoxinPpb());
        double gradePenalty = gradePenalty(input.grade());

        double worst = Math.max(Math.max(mould, insect), Math.max(aflatoxin, gradePenalty));
        String driver = describeQualityDriver(mould, insect, aflatoxin, gradePenalty, worst, input);
        return contribution(factor, worst, driver);
    }

    private FactorContribution moistureTrendFactor(RiskInput input) {
        RiskFactor factor = RiskFactor.MOISTURE_TREND;
        List<MoisturePoint> points = input.recentMoisture();

        if (points == null || points.size() < 2) {
            return contribution(factor, 0.0, "Not enough readings to establish a trend");
        }

        List<MoisturePoint> window = points.stream()
                .sorted(Comparator.comparing(MoisturePoint::recordedAt))
                .toList();
        MoisturePoint oldest = window.get(0);
        MoisturePoint newest = window.get(window.size() - 1);

        long days = Math.max(1, ChronoUnit.DAYS.between(oldest.recordedAt(), newest.recordedAt()));
        double changePerWeek = newest.moisturePct().subtract(oldest.moisturePct())
                .doubleValue() / days * 7.0;

        if (changePerWeek <= 0) {
            return contribution(factor, 0.0,
                    "Moisture is steady or falling (%.2f%% per week)".formatted(changePerWeek));
        }

        double alertRate = properties.getTrendAlertPctPerWeek().doubleValue();
        double ratio = clamp(changePerWeek / alertRate);
        return contribution(factor, ratio,
                "Moisture rising %.2f%% per week across the last %d readings"
                        .formatted(changePerWeek, window.size()));
    }

    private FactorContribution storageConditionFactor(RiskInput input) {
        RiskFactor factor = RiskFactor.STORAGE_CONDITIONS;

        if (input.binType() == null) {
            return contribution(factor, 1.0, "Lot is not assigned to a storage bin");
        }
        if (input.binAerated()) {
            return contribution(factor, 0.0, "Held in an aerated bin that can be cooled actively");
        }

        double ratio = switch (input.binType()) {
            case SILO -> 0.5;
            case FLAT_STORE, BAG_STACK -> 0.7;
            case BUNKER -> 1.0;
        };
        return contribution(factor, ratio,
                "Held in a non-aerated " + input.binType().name().toLowerCase().replace('_', ' '));
    }

    // -----------------------------------------------------------------
    // Recommendation
    // -----------------------------------------------------------------

    private String recommendAction(RiskLevel level, List<FactorContribution> factors,
                                   RiskInput input, int allowableDays) {
        if (level == RiskLevel.LOW) {
            return "No action needed. Continue routine monitoring.";
        }

        FactorContribution dominant = factors.stream()
                .max(Comparator.comparingDouble(FactorContribution::points))
                .orElseThrow();

        String urgency = level == RiskLevel.CRITICAL ? "Immediately" : "Within the next few days";

        return switch (dominant.factor()) {
            case MOISTURE -> urgency + ": dry this lot down to "
                    + input.safeMoisturePct().toPlainString() + "% moisture or dispatch it first.";
            case TEMPERATURE -> urgency + ": aerate or turn the bin to bring the lot back under "
                    + input.safeTemperatureC().toPlainString() + " C.";
            case STORAGE_LIFE -> allowableDays <= 0
                    ? urgency + ": storage life is exhausted. Re-inspect and dispatch or downgrade."
                    : urgency + ": prioritise this lot for dispatch; roughly "
                            + allowableDays + " days of safe storage remain at current conditions.";
            case QUALITY -> urgency + ": re-inspect and consider downgrading, segregating, "
                    + "or disposing of this lot.";
            case MOISTURE_TREND -> urgency + ": moisture is climbing. Check the bin for leaks, "
                    + "condensation, or a hot spot before it spreads.";
            case STORAGE_CONDITIONS -> urgency + ": move this lot to an aerated bin, "
                    + "or increase the inspection frequency while it stays where it is.";
        };
    }

    // -----------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------

    /**
     * Where a measurement sits between its safe and critical levels: 0 at or
     * below safe, 1 at or above critical, linear in between.
     */
    private double bandPosition(BigDecimal measured, BigDecimal safe, BigDecimal critical) {
        double span = critical.subtract(safe).doubleValue();
        if (span <= 0) {
            // Degenerate configuration: treat anything above safe as critical.
            return measured.compareTo(safe) > 0 ? 1.0 : 0.0;
        }
        return clamp(measured.subtract(safe).doubleValue() / span);
    }

    private double ratioAgainst(BigDecimal measured, BigDecimal reference) {
        if (measured == null || reference == null || reference.signum() <= 0) {
            return 0;
        }
        return clamp(measured.doubleValue() / reference.doubleValue());
    }

    private double gradePenalty(GrainGrade grade) {
        if (grade == null) {
            return properties.getUninspectedPenaltyRatio();
        }
        return switch (grade) {
            case A -> 0.0;
            case B -> 0.25;
            case C -> 0.60;
            case REJECT -> 1.0;
            case UNGRADED -> properties.getUninspectedPenaltyRatio();
        };
    }

    private String describeQualityDriver(double mould, double insect, double aflatoxin,
                                         double gradePenalty, double worst, RiskInput input) {
        if (worst == 0) {
            return "Inspection found no quality concerns";
        }
        if (worst == mould) {
            return "Mould damage at " + input.mouldDamagePct().toPlainString() + "%";
        }
        if (worst == insect) {
            return "Insect damage at " + input.insectDamagePct().toPlainString() + "%";
        }
        if (worst == aflatoxin) {
            return "Aflatoxin at " + input.aflatoxinPpb().toPlainString() + " ppb against a ceiling of "
                    + input.maxAflatoxinPpb().toPlainString() + " ppb";
        }
        if (worst == gradePenalty) {
            return "Lot is graded " + (input.grade() == null ? "UNGRADED" : input.grade().name());
        }
        return "Quality indicators outside preferred range";
    }

    private boolean isStale(Instant lastReadingAt, Instant now) {
        if (lastReadingAt == null) {
            return true;
        }
        return Duration.between(lastReadingAt, now).toDays() > properties.getReadingFreshnessDays();
    }

    private double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private FactorContribution contribution(RiskFactor factor, double ratio, String detail) {
        double bounded = clamp(ratio);
        double points = Math.round(factor.weight() * bounded * 10.0) / 10.0;
        return new FactorContribution(factor, factor.label(), factor.weight(), bounded, points, detail);
    }

    // -----------------------------------------------------------------
    // Value types
    // -----------------------------------------------------------------

    /** One moisture observation, used for trend analysis. */
    public record MoisturePoint(Instant recordedAt, BigDecimal moisturePct) {
    }

    /**
     * Everything the model needs about one lot, flattened so the engine has no
     * dependency on JPA entities or on the current transaction.
     */
    public record RiskInput(
            String lotCode,
            BigDecimal moisturePct,
            BigDecimal temperatureC,
            Instant lastReadingAt,
            BigDecimal safeMoisturePct,
            BigDecimal criticalMoisturePct,
            BigDecimal safeTemperatureC,
            BigDecimal criticalTemperatureC,
            int shelfLifeDays,
            LocalDate intakeDate,
            LocalDate expiryDate,
            GrainGrade grade,
            boolean hasInspection,
            BigDecimal mouldDamagePct,
            BigDecimal insectDamagePct,
            BigDecimal aflatoxinPpb,
            BigDecimal maxAflatoxinPpb,
            List<MoisturePoint> recentMoisture,
            BinType binType,
            boolean binAerated) {
    }

    /**
     * @param ratio  how bad this factor is, 0 to 1
     * @param points {@code ratio} scaled by the factor's weight
     */
    public record FactorContribution(
            RiskFactor factor,
            String label,
            int weight,
            double ratio,
            double points,
            String detail) {
    }

    public record RiskEvaluation(
            int score,
            RiskLevel riskLevel,
            List<FactorContribution> factors,
            int allowableStorageDays,
            String recommendedAction) {
    }
}
