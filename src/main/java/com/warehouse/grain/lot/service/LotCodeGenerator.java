package com.warehouse.grain.lot.service;

import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * Builds human-readable lot codes of the form {@code MAIZE-20260821-001}.
 *
 * <p>Operators read these off tickets and bin cards, so they carry the
 * commodity and intake date rather than being opaque identifiers. The sequence
 * restarts each day per commodity. A unique constraint on the column is the
 * real guarantee; the probe-and-increment here just avoids most collisions.
 */
@Component
@RequiredArgsConstructor
public class LotCodeGenerator {

    private static final DateTimeFormatter DATE_PART = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final int MAX_PER_DAY = 999;

    private final GrainLotRepository lotRepository;

    public String next(GrainType grainType, LocalDate intakeDate) {
        String prefix = "%s-%s-".formatted(grainType.getCode(), intakeDate.format(DATE_PART));

        for (int sequence = 1; sequence <= MAX_PER_DAY; sequence++) {
            String candidate = prefix + "%03d".formatted(sequence);
            if (!lotRepository.existsByLotCode(candidate)) {
                return candidate;
            }
        }
        throw new BusinessRuleException("More than " + MAX_PER_DAY + " lots of "
                + grainType.getCode() + " already exist for " + intakeDate);
    }

    /** Child code for a split, e.g. {@code MAIZE-20260821-001-S1}. */
    public String nextSplit(String parentLotCode) {
        for (int sequence = 1; sequence <= MAX_PER_DAY; sequence++) {
            String candidate = parentLotCode + "-S" + sequence;
            if (!lotRepository.existsByLotCode(candidate)) {
                return candidate;
            }
        }
        throw new BusinessRuleException("Lot " + parentLotCode + " has been split too many times");
    }
}
