package com.warehouse.grain.quality.web;

import com.warehouse.grain.common.web.PageResponse;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.LotStatus;
import com.warehouse.grain.quality.domain.InspectionType;
import com.warehouse.grain.quality.domain.QualityInspection;
import com.warehouse.grain.quality.service.GradingService.CriterionFailure;
import com.warehouse.grain.quality.service.QualityInspectionService;
import com.warehouse.grain.quality.service.QualityInspectionService.InspectionOutcome;
import com.warehouse.grain.quality.service.QualityInspectionService.RecordInspectionCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Quality inspection and grading.
 *
 * <p>Recording an inspection is restricted to inspectors and above, because it
 * is what moves a lot out of quarantine and sets the grade the dispatch rules
 * then trust.
 */
@RestController
@RequestMapping("/api/lots/{lotId}/inspections")
@RequiredArgsConstructor
@Tag(name = "Quality", description = "Quality inspections and grade assignment")
public class QualityInspectionController {

    private final QualityInspectionService inspectionService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN', 'QUALITY_INSPECTOR')")
    @Operation(summary = "Record an inspection and grade the lot",
            description = "Grades from the configured tolerances, revises the expiry date to match "
                    + "the measured condition, and releases the lot from quarantine when the grade "
                    + "allows. Supply assignedGrade with overrideReason to override the computed grade.")
    public InspectionResponse record(@PathVariable Long lotId,
                                     @Valid @RequestBody InspectionRequest request) {
        return InspectionResponse.from(inspectionService.record(lotId, request.toCommand()));
    }

    @GetMapping
    @Operation(summary = "Inspection history for a lot, newest first")
    public PageResponse<InspectionSummary> history(@PathVariable Long lotId,
                                                   @PageableDefault(size = 20) Pageable pageable) {
        return PageResponse.from(inspectionService.history(lotId, pageable), InspectionSummary::from);
    }

    @GetMapping("/latest")
    @Operation(summary = "Most recent inspection for a lot")
    public InspectionSummary latest(@PathVariable Long lotId) {
        return inspectionService.latestFor(lotId)
                .map(InspectionSummary::from)
                .orElseThrow(() -> new com.warehouse.grain.common.exception.ResourceNotFoundException(
                        "No inspection recorded for lot " + lotId));
    }

    // -----------------------------------------------------------------

    public record InspectionRequest(
            InspectionType inspectionType,
            Instant inspectedAt,

            @NotNull(message = "moisturePct is required")
            @DecimalMin(value = "0.0") @DecimalMax(value = "60.0")
            BigDecimal moisturePct,

            @DecimalMin(value = "-40.0") @DecimalMax(value = "80.0")
            BigDecimal temperatureC,

            @DecimalMin(value = "0.0") @DecimalMax(value = "100.0") BigDecimal foreignMatterPct,
            @DecimalMin(value = "0.0") @DecimalMax(value = "100.0") BigDecimal brokenGrainsPct,
            @DecimalMin(value = "0.0") @DecimalMax(value = "100.0") BigDecimal insectDamagePct,
            @DecimalMin(value = "0.0") @DecimalMax(value = "100.0") BigDecimal mouldDamagePct,
            @DecimalMin(value = "0.0") BigDecimal aflatoxinPpb,
            @DecimalMin(value = "0.0") BigDecimal testWeightKgHl,

            GrainGrade assignedGrade,
            @Size(max = 500) String overrideReason,
            @Size(max = 1000) String notes) {

        RecordInspectionCommand toCommand() {
            return new RecordInspectionCommand(inspectionType, inspectedAt, moisturePct, temperatureC,
                    foreignMatterPct, brokenGrainsPct, insectDamagePct, mouldDamagePct,
                    aflatoxinPpb, testWeightKgHl, assignedGrade, overrideReason, notes);
        }
    }

    /**
     * @param limitingFactors tolerances that kept the lot out of the next grade up
     * @param statusChanged   true when the inspection moved the lot between states
     */
    public record InspectionResponse(
            InspectionSummary inspection,
            List<LimitingFactor> limitingFactors,
            LotStatus lotStatus,
            boolean statusChanged) {

        public static InspectionResponse from(InspectionOutcome outcome) {
            return new InspectionResponse(
                    InspectionSummary.from(outcome.inspection()),
                    outcome.grading().limitingFactors().stream().map(LimitingFactor::from).toList(),
                    outcome.lotStatus(),
                    outcome.statusChanged());
        }
    }

    public record LimitingFactor(String criterion, BigDecimal measured, BigDecimal limit, String message) {

        public static LimitingFactor from(CriterionFailure failure) {
            return new LimitingFactor(failure.criterion(), failure.measured(),
                    failure.limit(), failure.message());
        }
    }

    public record InspectionSummary(
            Long id,
            Long lotId,
            String lotCode,
            Instant inspectedAt,
            InspectionType inspectionType,
            BigDecimal moisturePct,
            BigDecimal temperatureC,
            BigDecimal foreignMatterPct,
            BigDecimal brokenGrainsPct,
            BigDecimal insectDamagePct,
            BigDecimal mouldDamagePct,
            BigDecimal aflatoxinPpb,
            BigDecimal testWeightKgHl,
            GrainGrade computedGrade,
            GrainGrade assignedGrade,
            boolean overridden,
            String overrideReason,
            String inspector,
            String notes) {

        public static InspectionSummary from(QualityInspection inspection) {
            return new InspectionSummary(
                    inspection.getId(),
                    inspection.getGrainLot().getId(),
                    inspection.getGrainLot().getLotCode(),
                    inspection.getInspectedAt(),
                    inspection.getInspectionType(),
                    inspection.getMoisturePct(),
                    inspection.getTemperatureC(),
                    inspection.getForeignMatterPct(),
                    inspection.getBrokenGrainsPct(),
                    inspection.getInsectDamagePct(),
                    inspection.getMouldDamagePct(),
                    inspection.getAflatoxinPpb(),
                    inspection.getTestWeightKgHl(),
                    inspection.getComputedGrade(),
                    inspection.getAssignedGrade(),
                    inspection.isOverridden(),
                    inspection.getOverrideReason(),
                    inspection.getInspector(),
                    inspection.getNotes());
        }
    }
}
