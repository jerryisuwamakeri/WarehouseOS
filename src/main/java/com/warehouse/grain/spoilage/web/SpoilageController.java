package com.warehouse.grain.spoilage.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.warehouse.grain.common.exception.ResourceNotFoundException;
import com.warehouse.grain.common.web.PageResponse;
import com.warehouse.grain.spoilage.domain.AssessmentTrigger;
import com.warehouse.grain.spoilage.domain.RiskFactor;
import com.warehouse.grain.spoilage.domain.RiskLevel;
import com.warehouse.grain.spoilage.domain.SpoilageAssessment;
import com.warehouse.grain.spoilage.repository.SpoilageAssessmentRepository;
import com.warehouse.grain.spoilage.service.SpoilageAssessmentService;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine.FactorContribution;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine.RiskEvaluation;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/**
 * Spoilage risk scoring.
 *
 * <p>Every response carries the per-factor breakdown, not just the headline
 * score. A number an operator cannot interrogate is a number they will learn to
 * ignore, so "why" travels with "how much" throughout.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Spoilage risk", description = "Risk scoring, factor breakdowns, and recommended actions")
public class SpoilageController {

    private final SpoilageAssessmentService assessmentService;
    private final SpoilageAssessmentRepository assessmentRepository;
    private final ObjectMapper objectMapper;

    @PostMapping("/lots/{lotId}/spoilage-assessments")
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER', 'QUALITY_INSPECTOR')")
    @Operation(summary = "Re-assess a lot now and store the result")
    public AssessmentResponse assess(@PathVariable Long lotId) {
        return toResponse(assessmentService.assessById(lotId, AssessmentTrigger.MANUAL));
    }

    @GetMapping("/lots/{lotId}/spoilage-assessments")
    @Operation(summary = "Assessment history for a lot, newest first")
    public PageResponse<AssessmentResponse> history(@PathVariable Long lotId,
                                                    @PageableDefault(size = 20) Pageable pageable) {
        return PageResponse.from(
                assessmentRepository.findByGrainLotIdOrderByAssessedAtDesc(lotId, pageable),
                this::toResponse);
    }

    @GetMapping("/lots/{lotId}/spoilage-assessments/latest")
    @Operation(summary = "Most recent stored assessment for a lot")
    public AssessmentResponse latest(@PathVariable Long lotId) {
        return assessmentService.latestFor(lotId)
                .map(this::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No spoilage assessment recorded for lot " + lotId));
    }

    @GetMapping("/lots/{lotId}/spoilage-assessments/preview")
    @Operation(summary = "Score a lot without storing the result",
            description = "Runs the same model as a real assessment. Useful for checking the effect "
                    + "of a reading before committing to it.")
    public EvaluationResponse preview(@PathVariable Long lotId) {
        return EvaluationResponse.from(assessmentService.preview(lotId));
    }

    @PostMapping("/spoilage-assessments/sweep")
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER')")
    @Operation(summary = "Re-assess the lots whose scores are most out of date",
            description = "The same sweep the scheduler runs, triggered on demand.")
    public SweepResponse sweep() {
        int assessed = assessmentService.sweep();
        return new SweepResponse(assessed, Instant.now());
    }

    // -----------------------------------------------------------------

    private AssessmentResponse toResponse(SpoilageAssessment assessment) {
        return new AssessmentResponse(
                assessment.getId(),
                assessment.getGrainLot().getId(),
                assessment.getGrainLot().getLotCode(),
                assessment.getAssessedAt(),
                assessment.getScore(),
                assessment.getRiskLevel(),
                parseFactors(assessment.getFactorsJson()),
                assessment.getAllowableStorageDays(),
                assessment.getRecommendedAction(),
                assessment.getTriggeredBy());
    }

    /** The stored breakdown is explanatory: a parse failure must not fail the read. */
    private List<FactorResponse> parseFactors(String json) {
        try {
            List<FactorContribution> contributions = objectMapper.readValue(json,
                    objectMapper.getTypeFactory()
                            .constructCollectionType(List.class, FactorContribution.class));
            return contributions.stream().map(FactorResponse::from).toList();
        } catch (JsonProcessingException ex) {
            log.warn("Could not parse stored spoilage factors", ex);
            return List.of();
        }
    }

    // -----------------------------------------------------------------

    public record AssessmentResponse(
            Long id,
            Long lotId,
            String lotCode,
            Instant assessedAt,
            int score,
            RiskLevel riskLevel,
            List<FactorResponse> factors,
            Integer allowableStorageDays,
            String recommendedAction,
            AssessmentTrigger triggeredBy) {
    }

    /**
     * @param weight the factor's maximum possible contribution
     * @param points what it actually contributed
     * @param ratio  how bad this factor is, 0 to 1
     */
    public record FactorResponse(
            RiskFactor factor,
            String label,
            int weight,
            double ratio,
            double points,
            String detail) {

        public static FactorResponse from(FactorContribution contribution) {
            return new FactorResponse(contribution.factor(), contribution.label(),
                    contribution.weight(), contribution.ratio(), contribution.points(),
                    contribution.detail());
        }
    }

    public record EvaluationResponse(
            int score,
            RiskLevel riskLevel,
            List<FactorResponse> factors,
            int allowableStorageDays,
            String recommendedAction) {

        public static EvaluationResponse from(RiskEvaluation evaluation) {
            return new EvaluationResponse(
                    evaluation.score(),
                    evaluation.riskLevel(),
                    evaluation.factors().stream().map(FactorResponse::from).toList(),
                    evaluation.allowableStorageDays(),
                    evaluation.recommendedAction());
        }
    }

    public record SweepResponse(int lotsAssessed, Instant completedAt) {
    }
}
