package com.warehouse.grain.spoilage.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically re-scores stored lots.
 *
 * <p>Assessments are also triggered by readings, inspections, and movements.
 * This sweep exists to catch the opposite case: a lot nobody has touched, whose
 * risk is rising purely because time is passing.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.spoilage", name = "sweep-enabled", havingValue = "true",
        matchIfMissing = true)
@Slf4j
public class SpoilageSweepJob {

    private final SpoilageAssessmentService assessmentService;

    @Scheduled(cron = "${app.spoilage.sweep-cron:0 0 */6 * * *}")
    public void run() {
        log.info("Starting scheduled spoilage risk sweep");
        try {
            assessmentService.sweep();
        } catch (RuntimeException ex) {
            log.error("Spoilage risk sweep failed", ex);
        }
    }
}
