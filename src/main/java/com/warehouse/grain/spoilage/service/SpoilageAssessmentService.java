package com.warehouse.grain.spoilage.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.catalog.domain.StorageBin;
import com.warehouse.grain.common.exception.ResourceNotFoundException;
import com.warehouse.grain.condition.domain.ConditionReading;
import com.warehouse.grain.condition.repository.ConditionReadingRepository;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import com.warehouse.grain.quality.domain.QualityInspection;
import com.warehouse.grain.quality.repository.QualityInspectionRepository;
import com.warehouse.grain.spoilage.domain.AssessmentTrigger;
import com.warehouse.grain.spoilage.domain.RiskLevel;
import com.warehouse.grain.spoilage.domain.SpoilageAssessment;
import com.warehouse.grain.spoilage.repository.SpoilageAssessmentRepository;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine.MoisturePoint;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine.RiskEvaluation;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine.RiskInput;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

/**
 * Runs the spoilage model against stored lots and records the result.
 *
 * <p>Assembling the model's input is the bulk of the work: current condition
 * comes from the lot, quality indicators from its latest inspection, and the
 * moisture trend from its recent readings.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SpoilageAssessmentService {

    private final GrainLotRepository lotRepository;
    private final ConditionReadingRepository readingRepository;
    private final QualityInspectionRepository inspectionRepository;
    private final SpoilageAssessmentRepository assessmentRepository;
    private final SpoilageRiskEngine engine;
    private final SpoilageProperties properties;
    private final ObjectMapper objectMapper;
    private final ZoneId zoneId = ZoneId.systemDefault();

    @Transactional
    public SpoilageAssessment assessById(Long lotId, AssessmentTrigger trigger) {
        GrainLot lot = lotRepository.findById(lotId)
                .orElseThrow(() -> ResourceNotFoundException.of("Grain lot", lotId));
        return assess(lot, trigger);
    }

    /**
     * Scores a lot, stores the assessment, and copies the headline figures onto
     * the lot so inventory screens can filter on risk without a join.
     */
    @Transactional
    public SpoilageAssessment assess(GrainLot lot, AssessmentTrigger trigger) {
        Instant now = Instant.now();
        LocalDate today = LocalDate.ofInstant(now, zoneId);

        RiskEvaluation evaluation = engine.evaluate(buildInput(lot), today, now);

        SpoilageAssessment assessment = new SpoilageAssessment();
        assessment.setGrainLot(lot);
        assessment.setAssessedAt(now);
        assessment.setScore(evaluation.score());
        assessment.setRiskLevel(evaluation.riskLevel());
        assessment.setFactorsJson(serialiseFactors(evaluation));
        assessment.setAllowableStorageDays(evaluation.allowableStorageDays());
        assessment.setRecommendedAction(evaluation.recommendedAction());
        assessment.setTriggeredBy(trigger);

        RiskLevel previous = lot.getSpoilageRiskLevel();
        lot.setSpoilageRiskScore(evaluation.score());
        lot.setSpoilageRiskLevel(evaluation.riskLevel());
        lot.setLastAssessedAt(now);

        if (evaluation.riskLevel().requiresAction() && evaluation.riskLevel() != previous) {
            log.warn("Lot {} moved to {} spoilage risk (score {}): {}",
                    lot.getLotCode(), evaluation.riskLevel(), evaluation.score(),
                    evaluation.recommendedAction());
        }

        return assessmentRepository.save(assessment);
    }

    /**
     * Re-scores the lots whose assessments are most out of date. Lots that have
     * never been assessed are taken first.
     */
    @Transactional
    public int sweep() {
        List<GrainLot> due = lotRepository.findLotsDueForAssessment(
                PageRequest.of(0, properties.getSweepBatchSize()));

        int assessed = 0;
        for (GrainLot lot : due) {
            try {
                assess(lot, AssessmentTrigger.SCHEDULED);
                assessed++;
            } catch (RuntimeException ex) {
                // One bad lot must not stop the sweep.
                log.error("Spoilage assessment failed for lot {}", lot.getLotCode(), ex);
            }
        }
        log.info("Spoilage sweep assessed {} of {} candidate lots", assessed, due.size());
        return assessed;
    }

    @Transactional(readOnly = true)
    public Optional<SpoilageAssessment> latestFor(Long lotId) {
        return assessmentRepository.findFirstByGrainLotIdOrderByAssessedAtDesc(lotId);
    }

    /** Scores a lot without saving anything, for "what if" checks. */
    @Transactional(readOnly = true)
    public RiskEvaluation preview(Long lotId) {
        GrainLot lot = lotRepository.findById(lotId)
                .orElseThrow(() -> ResourceNotFoundException.of("Grain lot", lotId));
        Instant now = Instant.now();
        return engine.evaluate(buildInput(lot), LocalDate.ofInstant(now, zoneId), now);
    }

    // -----------------------------------------------------------------

    private RiskInput buildInput(GrainLot lot) {
        GrainType grainType = lot.getGrainType();
        Optional<QualityInspection> latestInspection =
                inspectionRepository.findFirstByGrainLotIdOrderByInspectedAtDesc(lot.getId());

        List<MoisturePoint> trend = readingRepository
                .findRecentMoistureReadings(lot.getId(),
                        PageRequest.of(0, properties.getTrendWindowSize()))
                .stream()
                .map(this::toMoisturePoint)
                .toList();

        StorageBin bin = lot.getStorageBin();

        return new RiskInput(
                lot.getLotCode(),
                lot.getCurrentMoisturePct(),
                lot.getCurrentTemperatureC(),
                lot.getLastReadingAt(),
                grainType.getSafeMoisturePct(),
                grainType.getCriticalMoisturePct(),
                grainType.getSafeTemperatureC(),
                grainType.getCriticalTemperatureC(),
                grainType.getDefaultShelfLifeDays(),
                lot.getIntakeDate(),
                lot.getExpiryDate(),
                lot.getGrade(),
                latestInspection.isPresent(),
                latestInspection.map(QualityInspection::getMouldDamagePct).orElse(null),
                latestInspection.map(QualityInspection::getInsectDamagePct).orElse(null),
                latestInspection.map(QualityInspection::getAflatoxinPpb).orElse(null),
                grainType.getMaxAflatoxinPpb(),
                trend,
                bin != null ? bin.getBinType() : null,
                bin != null && bin.isAerated());
    }

    private MoisturePoint toMoisturePoint(ConditionReading reading) {
        return new MoisturePoint(reading.getRecordedAt(), reading.getMoisturePct());
    }

    private String serialiseFactors(RiskEvaluation evaluation) {
        try {
            return objectMapper.writeValueAsString(evaluation.factors());
        } catch (JsonProcessingException ex) {
            // The breakdown is explanatory, not load-bearing: never fail an
            // assessment because it could not be serialised.
            log.error("Could not serialise spoilage factors", ex);
            return "[]";
        }
    }
}
