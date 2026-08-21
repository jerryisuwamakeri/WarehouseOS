package com.warehouse.grain.condition.service;

import com.warehouse.grain.common.CurrentUser;
import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.common.exception.ResourceNotFoundException;
import com.warehouse.grain.condition.domain.ConditionReading;
import com.warehouse.grain.condition.domain.ReadingSource;
import com.warehouse.grain.condition.repository.ConditionReadingRepository;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.repository.GrainLotRepository;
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
import java.util.List;

/**
 * Records moisture and temperature observations against lots.
 *
 * <p>Each reading is kept as history and, when it is the newest one seen for
 * the lot, copied onto the lot as its current condition. Because that current
 * condition drives spoilage scoring, a new reading re-runs the assessment.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ConditionReadingService {

    private static final BigDecimal MIN_MOISTURE = BigDecimal.ZERO;
    private static final BigDecimal MAX_MOISTURE = new BigDecimal("60");
    private static final BigDecimal MIN_TEMPERATURE = new BigDecimal("-40");
    private static final BigDecimal MAX_TEMPERATURE = new BigDecimal("80");

    private final ConditionReadingRepository readingRepository;
    private final GrainLotRepository lotRepository;
    private final SpoilageAssessmentService assessmentService;

    @Transactional
    public ConditionReading record(Long lotId, RecordReadingCommand command) {
        GrainLot lot = lotRepository.findByIdForUpdate(lotId)
                .orElseThrow(() -> ResourceNotFoundException.of("Grain lot", lotId));

        if (lot.getStatus().isClosed()) {
            throw new BusinessRuleException("Lot " + lot.getLotCode() + " is "
                    + lot.getStatus() + "; readings can no longer be recorded against it");
        }

        Instant recordedAt = command.recordedAt() != null ? command.recordedAt() : Instant.now();
        validate(command, recordedAt);

        ConditionReading reading = new ConditionReading();
        reading.setGrainLot(lot);
        reading.setStorageBin(lot.getStorageBin());
        reading.setRecordedAt(recordedAt);
        reading.setMoisturePct(command.moisturePct());
        reading.setTemperatureC(command.temperatureC());
        reading.setHumidityPct(command.humidityPct());
        reading.setCo2Ppm(command.co2Ppm());
        reading.setSource(command.source() != null ? command.source() : ReadingSource.MANUAL);
        reading.setSensorRef(command.sensorRef());
        reading.setRecordedBy(CurrentUser.username());

        ConditionReading saved = readingRepository.save(reading);

        if (applyToLot(lot, saved)) {
            assessmentService.assess(lot, AssessmentTrigger.READING);
        }
        return saved;
    }

    /** Captures the weighbridge measurements taken as a lot is received. */
    @Transactional
    public ConditionReading recordIntakeReading(GrainLot lot, BigDecimal moisturePct,
                                                BigDecimal temperatureC) {
        ConditionReading reading = new ConditionReading();
        reading.setGrainLot(lot);
        reading.setStorageBin(lot.getStorageBin());
        reading.setRecordedAt(Instant.now());
        reading.setMoisturePct(moisturePct);
        reading.setTemperatureC(temperatureC);
        reading.setSource(ReadingSource.MANUAL);
        reading.setSensorRef(null);
        reading.setRecordedBy(CurrentUser.username());

        ConditionReading saved = readingRepository.save(reading);
        applyToLot(lot, saved);
        return saved;
    }

    /** Copies a reading taken during a quality inspection into the reading history. */
    @Transactional
    public ConditionReading recordInspectionReading(GrainLot lot, BigDecimal moisturePct,
                                                    BigDecimal temperatureC, Instant inspectedAt) {
        ConditionReading reading = new ConditionReading();
        reading.setGrainLot(lot);
        reading.setStorageBin(lot.getStorageBin());
        reading.setRecordedAt(inspectedAt);
        reading.setMoisturePct(moisturePct);
        reading.setTemperatureC(temperatureC);
        reading.setSource(ReadingSource.INSPECTION);
        reading.setRecordedBy(CurrentUser.username());

        ConditionReading saved = readingRepository.save(reading);
        applyToLot(lot, saved);
        return saved;
    }

    @Transactional(readOnly = true)
    public Page<ConditionReading> history(Long lotId, Pageable pageable) {
        return readingRepository.findByGrainLotIdOrderByRecordedAtDesc(lotId, pageable);
    }

    @Transactional(readOnly = true)
    public List<ConditionReading> historyBetween(Long lotId, Instant from, Instant to) {
        return readingRepository.findByGrainLotIdAndRecordedAtBetweenOrderByRecordedAtAsc(
                lotId, from, to);
    }

    // -----------------------------------------------------------------

    /**
     * Copies the reading onto the lot if it is the newest seen so far.
     *
     * <p>Back-dated readings are kept as history but must not overwrite a more
     * recent observation, or a late data entry would make a lot look stale.
     *
     * @return true when the lot's current condition changed
     */
    private boolean applyToLot(GrainLot lot, ConditionReading reading) {
        if (lot.getLastReadingAt() != null && reading.getRecordedAt().isBefore(lot.getLastReadingAt())) {
            log.debug("Reading for lot {} at {} predates the current reading at {}; kept as history only",
                    lot.getLotCode(), reading.getRecordedAt(), lot.getLastReadingAt());
            return false;
        }

        if (reading.getMoisturePct() != null) {
            lot.setCurrentMoisturePct(reading.getMoisturePct());
        }
        if (reading.getTemperatureC() != null) {
            lot.setCurrentTemperatureC(reading.getTemperatureC());
        }
        lot.setLastReadingAt(reading.getRecordedAt());
        return true;
    }

    private void validate(RecordReadingCommand command, Instant recordedAt) {
        if (command.moisturePct() == null && command.temperatureC() == null
                && command.humidityPct() == null && command.co2Ppm() == null) {
            throw new BusinessRuleException("A reading must carry at least one measurement");
        }
        if (recordedAt.isAfter(Instant.now().plusSeconds(60))) {
            throw new BusinessRuleException("recordedAt cannot be in the future");
        }
        assertInRange("moisturePct", command.moisturePct(), MIN_MOISTURE, MAX_MOISTURE);
        assertInRange("temperatureC", command.temperatureC(), MIN_TEMPERATURE, MAX_TEMPERATURE);
        assertInRange("humidityPct", command.humidityPct(), BigDecimal.ZERO, new BigDecimal("100"));
    }

    private void assertInRange(String field, BigDecimal value, BigDecimal min, BigDecimal max) {
        if (value == null) {
            return;
        }
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw new BusinessRuleException(field + " must be between "
                    + min.toPlainString() + " and " + max.toPlainString());
        }
    }

    /** A single condition observation. At least one measurement must be present. */
    public record RecordReadingCommand(
            BigDecimal moisturePct,
            BigDecimal temperatureC,
            BigDecimal humidityPct,
            Integer co2Ppm,
            Instant recordedAt,
            ReadingSource source,
            String sensorRef) {
    }
}
