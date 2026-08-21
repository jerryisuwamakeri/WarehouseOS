package com.warehouse.grain.condition.web;

import com.warehouse.grain.common.web.PageResponse;
import com.warehouse.grain.condition.domain.ConditionReading;
import com.warehouse.grain.condition.domain.ReadingSource;
import com.warehouse.grain.condition.service.ConditionReadingService;
import com.warehouse.grain.condition.service.ConditionReadingService.RecordReadingCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Moisture and temperature monitoring.
 *
 * <p>Recording is open to operators as well as inspectors: taking readings is
 * routine floor work, and making it harder than necessary is the fastest way to
 * end up with unmonitored lots.
 */
@RestController
@RequestMapping("/api/lots/{lotId}/readings")
@RequiredArgsConstructor
@Tag(name = "Condition monitoring", description = "Moisture, temperature, humidity, and CO2 readings")
public class ConditionReadingController {

    private final ConditionReadingService readingService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER', 'QUALITY_INSPECTOR', 'OPERATOR')")
    @Operation(summary = "Record a condition reading",
            description = "Re-runs the lot's spoilage assessment. A back-dated reading is kept as "
                    + "history but does not overwrite a more recent observation.")
    public ConditionReadingResponse record(@PathVariable Long lotId,
                                           @Valid @RequestBody ReadingRequest request) {
        ConditionReading reading = readingService.record(lotId, request.toCommand());
        return ConditionReadingResponse.from(reading);
    }

    @GetMapping
    @Operation(summary = "Reading history for a lot, newest first")
    public PageResponse<ConditionReadingResponse> history(
            @PathVariable Long lotId,
            @PageableDefault(size = 50) Pageable pageable) {
        return PageResponse.from(readingService.history(lotId, pageable), ConditionReadingResponse::from);
    }

    @GetMapping("/series")
    @Operation(summary = "Readings over a time window, oldest first",
            description = "Ordered for direct use as a moisture or temperature chart series.")
    public List<ConditionReadingResponse> series(
            @PathVariable Long lotId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return readingService.historyBetween(lotId, from, to).stream()
                .map(ConditionReadingResponse::from).toList();
    }

    /** At least one measurement must be supplied; the service rejects an empty reading. */
    public record ReadingRequest(
            @DecimalMin(value = "0.0", message = "moisturePct cannot be negative")
            @DecimalMax(value = "60.0", message = "moisturePct is implausibly high")
            BigDecimal moisturePct,

            @DecimalMin(value = "-40.0", message = "temperatureC is implausibly low")
            @DecimalMax(value = "80.0", message = "temperatureC is implausibly high")
            BigDecimal temperatureC,

            @DecimalMin(value = "0.0") @DecimalMax(value = "100.0")
            BigDecimal humidityPct,

            Integer co2Ppm,
            Instant recordedAt,
            ReadingSource source,
            String sensorRef) {

        RecordReadingCommand toCommand() {
            return new RecordReadingCommand(moisturePct, temperatureC, humidityPct,
                    co2Ppm, recordedAt, source, sensorRef);
        }
    }

    public record ConditionReadingResponse(
            Long id,
            Long lotId,
            String lotCode,
            Long storageBinId,
            Instant recordedAt,
            BigDecimal moisturePct,
            BigDecimal temperatureC,
            BigDecimal humidityPct,
            Integer co2Ppm,
            ReadingSource source,
            String sensorRef,
            String recordedBy) {

        public static ConditionReadingResponse from(ConditionReading reading) {
            return new ConditionReadingResponse(
                    reading.getId(),
                    reading.getGrainLot().getId(),
                    reading.getGrainLot().getLotCode(),
                    reading.getStorageBin() != null ? reading.getStorageBin().getId() : null,
                    reading.getRecordedAt(),
                    reading.getMoisturePct(),
                    reading.getTemperatureC(),
                    reading.getHumidityPct(),
                    reading.getCo2Ppm(),
                    reading.getSource(),
                    reading.getSensorRef(),
                    reading.getRecordedBy());
        }
    }
}
