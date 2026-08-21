package com.warehouse.grain.quality.service;

import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.common.CurrentUser;
import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.common.exception.ResourceNotFoundException;
import com.warehouse.grain.condition.service.ConditionReadingService;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.domain.LotStatus;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import com.warehouse.grain.lot.service.LotService;
import com.warehouse.grain.quality.domain.InspectionType;
import com.warehouse.grain.quality.domain.QualityInspection;
import com.warehouse.grain.quality.repository.QualityInspectionRepository;
import com.warehouse.grain.quality.service.GradingService.GradingResult;
import com.warehouse.grain.quality.service.GradingService.Measurements;
import com.warehouse.grain.spoilage.domain.AssessmentTrigger;
import com.warehouse.grain.spoilage.service.SpoilageAssessmentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

/**
 * Records inspections and applies their outcome to the lot.
 *
 * <p>An inspection does four things beyond storing measurements: it grades the
 * lot, it feeds moisture and temperature into the condition history, it revises
 * the expiry date now that the lot's real condition is known, and it moves the
 * lot out of quarantine when the grade allows.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class QualityInspectionService {

    private final QualityInspectionRepository inspectionRepository;
    private final GrainLotRepository lotRepository;
    private final GradingService gradingService;
    private final ConditionReadingService readingService;
    private final SpoilageAssessmentService assessmentService;
    private final LotService lotService;

    @Transactional
    public InspectionOutcome record(Long lotId, RecordInspectionCommand command) {
        GrainLot lot = lotRepository.findByIdForUpdate(lotId)
                .orElseThrow(() -> ResourceNotFoundException.of("Grain lot", lotId));

        if (lot.getStatus().isClosed()) {
            throw new BusinessRuleException("Lot " + lot.getLotCode() + " is "
                    + lot.getStatus() + " and can no longer be inspected");
        }

        Instant inspectedAt = command.inspectedAt() != null ? command.inspectedAt() : Instant.now();
        if (inspectedAt.isAfter(Instant.now().plusSeconds(60))) {
            throw new BusinessRuleException("inspectedAt cannot be in the future");
        }

        GrainType grainType = lot.getGrainType();
        Measurements measurements = new Measurements(
                command.moisturePct(),
                defaultZero(command.foreignMatterPct()),
                defaultZero(command.brokenGrainsPct()),
                defaultZero(command.insectDamagePct()),
                defaultZero(command.mouldDamagePct()),
                command.aflatoxinPpb(),
                command.testWeightKgHl());

        GradingResult grading = gradingService.grade(grainType, measurements);
        GrainGrade assignedGrade = resolveAssignedGrade(grainType, command, grading, measurements);

        QualityInspection inspection = new QualityInspection();
        inspection.setGrainLot(lot);
        inspection.setInspectedAt(inspectedAt);
        inspection.setInspectionType(command.inspectionType() != null
                ? command.inspectionType() : InspectionType.PERIODIC);
        inspection.setMoisturePct(command.moisturePct());
        inspection.setTemperatureC(command.temperatureC());
        inspection.setForeignMatterPct(defaultZero(command.foreignMatterPct()));
        inspection.setBrokenGrainsPct(defaultZero(command.brokenGrainsPct()));
        inspection.setInsectDamagePct(defaultZero(command.insectDamagePct()));
        inspection.setMouldDamagePct(defaultZero(command.mouldDamagePct()));
        inspection.setAflatoxinPpb(command.aflatoxinPpb());
        inspection.setTestWeightKgHl(command.testWeightKgHl());
        inspection.setComputedGrade(grading.grade());
        inspection.setAssignedGrade(assignedGrade);
        inspection.setOverrideReason(
                assignedGrade != grading.grade() ? command.overrideReason() : null);
        inspection.setInspector(CurrentUser.username());
        inspection.setNotes(command.notes());

        QualityInspection saved = inspectionRepository.save(inspection);

        readingService.recordInspectionReading(
                lot, command.moisturePct(), command.temperatureC(), inspectedAt);

        lot.setGrade(assignedGrade);
        lotService.refreshExpiryDate(lot);
        LotStatus previousStatus = lot.getStatus();
        applyGradeToStatus(lot, assignedGrade);

        assessmentService.assess(lot, AssessmentTrigger.INSPECTION);

        log.info("Inspected lot {}: computed {} assigned {} (status {} -> {})",
                lot.getLotCode(), grading.grade(), assignedGrade, previousStatus, lot.getStatus());

        return new InspectionOutcome(saved, grading, lot.getStatus(), previousStatus != lot.getStatus());
    }

    @Transactional(readOnly = true)
    public Page<QualityInspection> history(Long lotId, Pageable pageable) {
        return inspectionRepository.findByGrainLotIdOrderByInspectedAtDesc(lotId, pageable);
    }

    @Transactional(readOnly = true)
    public Optional<QualityInspection> latestFor(Long lotId) {
        return inspectionRepository.findFirstByGrainLotIdOrderByInspectedAtDesc(lotId);
    }

    /** Grades a set of measurements without saving anything, for pre-checks at the weighbridge. */
    @Transactional(readOnly = true)
    public GradingResult previewGrade(Long grainTypeId, Measurements measurements,
                                      GrainType grainType) {
        return gradingService.grade(grainType, measurements);
    }

    // -----------------------------------------------------------------

    /**
     * Decides the grade actually applied.
     *
     * <p>Inspectors may override the computed grade in either direction, but
     * never past a regulatory limit: a lot over the aflatoxin ceiling or above
     * critical moisture stays rejected regardless of who signs it off.
     */
    private GrainGrade resolveAssignedGrade(GrainType grainType, RecordInspectionCommand command,
                                            GradingResult grading, Measurements measurements) {
        GrainGrade override = command.assignedGrade();
        if (override == null || override == grading.grade()) {
            return grading.grade();
        }

        if (command.overrideReason() == null || command.overrideReason().isBlank()) {
            throw new BusinessRuleException(
                    "overrideReason is required when the assigned grade differs from the computed grade of "
                            + grading.grade());
        }
        if (override == GrainGrade.UNGRADED) {
            throw new BusinessRuleException("A completed inspection cannot leave the lot ungraded");
        }

        if (override.isDispatchable() && breachesHardLimit(grainType, measurements)) {
            throw new BusinessRuleException("Lot breaches a regulatory limit and cannot be "
                    + "overridden to grade " + override + ". Moisture above "
                    + grainType.getCriticalMoisturePct().toPlainString() + "% or aflatoxin above "
                    + grainType.getMaxAflatoxinPpb().toPlainString() + " ppb is a hard rejection.");
        }

        log.warn("Grade override on inspection: computed {} assigned {} by {} ({})",
                grading.grade(), override, CurrentUser.username(), command.overrideReason());
        return override;
    }

    private boolean breachesHardLimit(GrainType grainType, Measurements measurements) {
        boolean tooWet = measurements.moisturePct() != null
                && measurements.moisturePct().compareTo(grainType.getCriticalMoisturePct()) > 0;
        boolean tooToxic = measurements.aflatoxinPpb() != null
                && measurements.aflatoxinPpb().compareTo(grainType.getMaxAflatoxinPpb()) > 0;
        return tooWet || tooToxic;
    }

    /**
     * Moves the lot between quarantine, available, and hold based on the grade.
     *
     * <p>A rejected lot is put on hold rather than disposed of: the decision to
     * write off stock belongs to a person, not to a grading rule.
     */
    private void applyGradeToStatus(GrainLot lot, GrainGrade grade) {
        if (grade == GrainGrade.REJECT) {
            lot.setStatus(LotStatus.ON_HOLD);
            return;
        }
        if (lot.getStatus() == LotStatus.IN_QUARANTINE && grade.isDispatchable()) {
            lot.setStatus(LotStatus.AVAILABLE);
        }
    }

    private BigDecimal defaultZero(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    /**
     * Measurements from one inspection.
     *
     * @param assignedGrade   set only to override the computed grade
     * @param overrideReason  required whenever {@code assignedGrade} differs
     */
    public record RecordInspectionCommand(
            InspectionType inspectionType,
            Instant inspectedAt,
            BigDecimal moisturePct,
            BigDecimal temperatureC,
            BigDecimal foreignMatterPct,
            BigDecimal brokenGrainsPct,
            BigDecimal insectDamagePct,
            BigDecimal mouldDamagePct,
            BigDecimal aflatoxinPpb,
            BigDecimal testWeightKgHl,
            GrainGrade assignedGrade,
            String overrideReason,
            String notes) {
    }

    /**
     * @param grading       the computed result, including what limited the grade
     * @param statusChanged true when the inspection moved the lot between states
     */
    public record InspectionOutcome(
            QualityInspection inspection,
            GradingResult grading,
            LotStatus lotStatus,
            boolean statusChanged) {
    }
}
