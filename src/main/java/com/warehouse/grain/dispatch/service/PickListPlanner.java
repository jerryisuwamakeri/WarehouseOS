package com.warehouse.grain.dispatch.service;

import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import com.warehouse.grain.dispatch.domain.PickingStrategy;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Chooses which lots satisfy a requested quantity, and in what order.
 *
 * <p>The ordering is the whole point of the two strategies:
 *
 * <ul>
 *   <li><b>FIFO</b> picks the oldest intake first. It keeps stock rotating and
 *       matches how most contracts describe delivery.</li>
 *   <li><b>FEFO</b> picks the earliest expiry first. For grain this is usually
 *       the better choice, because expiry here is derived from moisture and
 *       temperature rather than from age alone: a wet lot received this week
 *       can be closer to spoiling than a dry lot received last season.</li>
 * </ul>
 *
 * <p>Candidate rows are locked for the duration of the transaction, so two
 * concurrent allocations cannot both promise the same kilograms.
 */
@Component
@RequiredArgsConstructor
public class PickListPlanner {

    /**
     * Upper bound on lots considered for one order. A pick list longer than
     * this is impractical to execute on the floor, and the cap keeps the locked
     * row set bounded.
     */
    private static final int MAX_CANDIDATE_LOTS = 200;

    private final GrainLotRepository lotRepository;

    /**
     * Builds a pick list covering as much of {@code requestedQuantityKg} as the
     * available stock allows.
     *
     * @return the chosen lines, in pick order; may be short of the request
     */
    public List<PickLine> plan(PickRequest request, LocalDate today) {
        List<GrainLot> candidates = fetchCandidates(request, today);

        List<PickLine> lines = new ArrayList<>();
        BigDecimal remaining = request.requestedQuantityKg();
        int sequence = request.startingSequence();

        for (GrainLot lot : candidates) {
            if (remaining.signum() <= 0) {
                break;
            }
            BigDecimal available = lot.availableQuantityKg();
            if (available.signum() <= 0) {
                continue;
            }
            BigDecimal take = available.min(remaining);
            lines.add(new PickLine(lot, take, sequence++));
            remaining = remaining.subtract(take);
        }
        return lines;
    }

    private List<GrainLot> fetchCandidates(PickRequest request, LocalDate today) {
        Collection<GrainGrade> grades = acceptableGrades(request.minimumGrade());
        PageRequest limit = PageRequest.of(0, MAX_CANDIDATE_LOTS);
        boolean fifo = request.strategy() == PickingStrategy.FIFO;

        if (request.reserveOnly()) {
            return fifo
                    ? lotRepository.findFifoCandidates(request.grainTypeId(), request.warehouseId(),
                            grades, request.includeExpired(), today, limit)
                    : lotRepository.findFefoCandidates(request.grainTypeId(), request.warehouseId(),
                            grades, request.includeExpired(), today, limit);
        }
        return fifo
                ? lotRepository.previewFifoCandidates(request.grainTypeId(), request.warehouseId(),
                        grades, request.includeExpired(), today, limit)
                : lotRepository.previewFefoCandidates(request.grainTypeId(), request.warehouseId(),
                        grades, request.includeExpired(), today, limit);
    }

    /**
     * Grades at or above the requested floor.
     *
     * <p>Returns null when no floor was given, which the query reads as "any
     * grade". Rejected and ungraded lots are never returned: neither is fit to
     * leave the site.
     */
    private Collection<GrainGrade> acceptableGrades(GrainGrade minimumGrade) {
        if (minimumGrade == null) {
            return null;
        }
        return Arrays.stream(GrainGrade.values())
                .filter(GrainGrade::isDispatchable)
                .filter(grade -> grade.meetsAtLeast(minimumGrade))
                .toList();
    }

    /**
     * @param includeExpired    when false, lots past their expiry date are skipped
     * @param startingSequence  first pick number to assign, so re-running
     *                          allocation on a partly filled order continues the
     *                          existing numbering
     * @param reserveOnly       true when the plan will actually reserve stock, in
     *                          which case candidate rows are locked; false for a
     *                          preview, which must not block anyone
     */
    public record PickRequest(
            Long grainTypeId,
            Long warehouseId,
            BigDecimal requestedQuantityKg,
            PickingStrategy strategy,
            GrainGrade minimumGrade,
            boolean includeExpired,
            int startingSequence,
            boolean reserveOnly) {
    }

    /** One line of a pick list: take this much from this lot, in this order. */
    public record PickLine(GrainLot lot, BigDecimal quantityKg, int sequence) {
    }
}
