package com.warehouse.grain.stock.web;

import com.warehouse.grain.common.web.PageResponse;
import com.warehouse.grain.stock.domain.MovementType;
import com.warehouse.grain.stock.domain.StockMovement;
import com.warehouse.grain.stock.repository.StockMovementRepository;
import com.warehouse.grain.stock.service.StockLedgerService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * The stock ledger.
 *
 * <p>Read-only by design. Movements are written as a side effect of the
 * operations that cause them, never posted directly, so the ledger cannot
 * disagree with the lot balances it explains.
 */
@RestController
@RequestMapping("/api/stock")
@RequiredArgsConstructor
@Tag(name = "Stock ledger", description = "Movement history and point-in-time balances")
public class StockController {

    private final StockMovementRepository movementRepository;
    private final StockLedgerService ledgerService;

    @GetMapping("/movements")
    @Operation(summary = "Browse movements, optionally filtered by type or time window")
    public PageResponse<MovementResponse> movements(
            @RequestParam(required = false) MovementType type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @PageableDefault(size = 50) Pageable pageable) {

        if (type != null) {
            return PageResponse.from(
                    movementRepository.findByMovementTypeOrderByOccurredAtDesc(type, pageable),
                    MovementResponse::from);
        }
        if (from != null && to != null) {
            return PageResponse.from(
                    movementRepository.findByOccurredAtBetweenOrderByOccurredAtDesc(from, to, pageable),
                    MovementResponse::from);
        }
        return PageResponse.from(movementRepository.findAllBy(pageable), MovementResponse::from);
    }

    @GetMapping("/lots/{lotId}/movements")
    @Operation(summary = "Full movement history for one lot, newest first")
    public PageResponse<MovementResponse> lotMovements(
            @PathVariable Long lotId,
            @PageableDefault(size = 50) Pageable pageable) {
        return PageResponse.from(
                movementRepository.findByGrainLotIdOrderByOccurredAtDescIdDesc(lotId, pageable),
                MovementResponse::from);
    }

    @GetMapping("/lots/{lotId}/balance")
    @Operation(summary = "Balance of a lot as at a past instant",
            description = "Read straight from the ledger rather than recomputed. Returns null when "
                    + "the lot had no movements by that time.")
    public BalanceResponse balanceAsOf(
            @PathVariable Long lotId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant asOf) {
        return new BalanceResponse(lotId, asOf, ledgerService.balanceAsOf(lotId, asOf));
    }

    @GetMapping("/throughput")
    @Operation(summary = "Total quantity moved per movement type over a window")
    public List<ThroughputRow> throughput(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        return movementRepository.summariseByTypeBetween(from, to).stream()
                .map(row -> new ThroughputRow(
                        (MovementType) row[0],
                        (BigDecimal) row[1],
                        ((Number) row[2]).longValue()))
                .toList();
    }

    // -----------------------------------------------------------------

    public record MovementResponse(
            Long id,
            Long lotId,
            String lotCode,
            MovementType movementType,
            BigDecimal quantityKg,
            BigDecimal balanceAfterKg,
            String fromBinCode,
            String toBinCode,
            String referenceType,
            Long referenceId,
            String reason,
            Instant occurredAt,
            String performedBy) {

        public static MovementResponse from(StockMovement movement) {
            return new MovementResponse(
                    movement.getId(),
                    movement.getGrainLot().getId(),
                    movement.getGrainLot().getLotCode(),
                    movement.getMovementType(),
                    movement.getQuantityKg(),
                    movement.getBalanceAfterKg(),
                    movement.getFromBin() != null ? movement.getFromBin().getCode() : null,
                    movement.getToBin() != null ? movement.getToBin().getCode() : null,
                    movement.getReferenceType(),
                    movement.getReferenceId(),
                    movement.getReason(),
                    movement.getOccurredAt(),
                    movement.getPerformedBy());
        }
    }

    public record BalanceResponse(Long lotId, Instant asOf, BigDecimal balanceKg) {
    }

    public record ThroughputRow(MovementType movementType, BigDecimal totalQuantityKg, long movementCount) {
    }
}
