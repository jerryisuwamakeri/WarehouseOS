package com.warehouse.grain.quality.service;

import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.quality.service.GradingProperties.Tier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a set of laboratory measurements into a quality grade.
 *
 * <p>Tiers are tried best first. A lot takes the first grade whose every
 * tolerance it meets; if it meets none, it is rejected. Two hard rules sit
 * above the tiers and reject outright, because no amount of good measurements
 * elsewhere makes them acceptable:
 *
 * <ul>
 *   <li>moisture above the commodity's critical level - the lot is unstable
 *       and must be dried before it can be graded at all;</li>
 *   <li>aflatoxin above the commodity's regulatory ceiling.</li>
 * </ul>
 *
 * <p>The result carries the tolerances that held the lot back, so an inspector
 * can see what would have to change for the next grade up.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class GradingService {

    /** Grades attempted, best first. */
    private static final List<GrainGrade> TIER_ORDER = List.of(GrainGrade.A, GrainGrade.B, GrainGrade.C);

    private final GradingProperties properties;

    public GradingResult grade(GrainType grainType, Measurements measurements) {
        List<CriterionFailure> hardFailures = checkHardLimits(grainType, measurements);
        if (!hardFailures.isEmpty()) {
            return new GradingResult(GrainGrade.REJECT, hardFailures);
        }

        List<CriterionFailure> failuresAtBestMissedTier = List.of();

        for (GrainGrade candidate : TIER_ORDER) {
            Tier tier = properties.getTiers().get(candidate);
            if (tier == null) {
                log.warn("No grading tier configured for grade {}; skipping it", candidate);
                continue;
            }
            List<CriterionFailure> failures = evaluateTier(grainType, measurements, tier);
            if (failures.isEmpty()) {
                return new GradingResult(candidate, failuresAtBestMissedTier);
            }
            if (failuresAtBestMissedTier.isEmpty()) {
                // Keep the failures from the highest grade the lot missed:
                // those are the ones worth showing the inspector.
                failuresAtBestMissedTier = failures;
            }
        }

        return new GradingResult(GrainGrade.REJECT, failuresAtBestMissedTier);
    }

    private List<CriterionFailure> checkHardLimits(GrainType grainType, Measurements m) {
        List<CriterionFailure> failures = new ArrayList<>();

        if (m.moisturePct() != null
                && m.moisturePct().compareTo(grainType.getCriticalMoisturePct()) > 0) {
            failures.add(new CriterionFailure("moisturePct", m.moisturePct(),
                    grainType.getCriticalMoisturePct(),
                    "Moisture exceeds the critical level for " + grainType.getName()
                            + "; the lot must be dried before it can be graded"));
        }

        if (m.aflatoxinPpb() != null
                && m.aflatoxinPpb().compareTo(grainType.getMaxAflatoxinPpb()) > 0) {
            failures.add(new CriterionFailure("aflatoxinPpb", m.aflatoxinPpb(),
                    grainType.getMaxAflatoxinPpb(),
                    "Aflatoxin exceeds the regulatory ceiling; the lot is not fit for consumption"));
        }

        return failures;
    }

    private List<CriterionFailure> evaluateTier(GrainType grainType, Measurements m, Tier tier) {
        List<CriterionFailure> failures = new ArrayList<>();

        BigDecimal moistureLimit = grainType.getSafeMoisturePct().add(tier.getMoistureMarginPct());
        addIfExceeded(failures, "moisturePct", m.moisturePct(), moistureLimit,
                "Moisture above tolerance");
        addIfExceeded(failures, "foreignMatterPct", m.foreignMatterPct(), tier.getForeignMatterPct(),
                "Foreign matter above tolerance");
        addIfExceeded(failures, "brokenGrainsPct", m.brokenGrainsPct(), tier.getBrokenGrainsPct(),
                "Broken grains above tolerance");
        addIfExceeded(failures, "insectDamagePct", m.insectDamagePct(), tier.getInsectDamagePct(),
                "Insect damage above tolerance");
        addIfExceeded(failures, "mouldDamagePct", m.mouldDamagePct(), tier.getMouldDamagePct(),
                "Mould damage above tolerance");
        addIfExceeded(failures, "aflatoxinPpb", m.aflatoxinPpb(), tier.getAflatoxinPpb(),
                "Aflatoxin above tolerance");

        // Test weight is a floor, not a ceiling, and only checked when both the
        // measurement and the commodity's reference density are known.
        BigDecimal reference = grainType.getTestWeightKgHl();
        if (m.testWeightKgHl() != null && reference != null && reference.signum() > 0) {
            BigDecimal minimum = reference.multiply(tier.getTestWeightRatio());
            if (m.testWeightKgHl().compareTo(minimum) < 0) {
                failures.add(new CriterionFailure("testWeightKgHl", m.testWeightKgHl(), minimum,
                        "Test weight below tolerance; grain is light or shrivelled"));
            }
        }

        return failures;
    }

    private void addIfExceeded(List<CriterionFailure> failures, String criterion,
                               BigDecimal measured, BigDecimal limit, String message) {
        if (measured != null && limit != null && measured.compareTo(limit) > 0) {
            failures.add(new CriterionFailure(criterion, measured, limit, message));
        }
    }

    /** Laboratory measurements for one inspection. Null means "not measured". */
    public record Measurements(
            BigDecimal moisturePct,
            BigDecimal foreignMatterPct,
            BigDecimal brokenGrainsPct,
            BigDecimal insectDamagePct,
            BigDecimal mouldDamagePct,
            BigDecimal aflatoxinPpb,
            BigDecimal testWeightKgHl) {
    }

    /** A tolerance the lot did not meet. */
    public record CriterionFailure(
            String criterion,
            BigDecimal measured,
            BigDecimal limit,
            String message) {
    }

    /**
     * @param grade           the grade the measurements earn
     * @param limitingFactors tolerances that kept the lot out of the next grade up
     */
    public record GradingResult(GrainGrade grade, List<CriterionFailure> limitingFactors) {
    }
}
