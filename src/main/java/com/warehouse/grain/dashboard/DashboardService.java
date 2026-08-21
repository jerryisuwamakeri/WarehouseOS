package com.warehouse.grain.dashboard;

import com.warehouse.grain.catalog.domain.StorageBin;
import com.warehouse.grain.catalog.repository.StorageBinRepository;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import com.warehouse.grain.lot.repository.StockSummaryRow;
import com.warehouse.grain.spoilage.domain.RiskLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregates the figures an operations screen opens with.
 *
 * <p>Deliberately assembled from the same repository queries the detail
 * endpoints use, so a number on the dashboard always agrees with the list it
 * links to.
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    /** Windows reported for upcoming expiries, in days. */
    private static final int URGENT_WINDOW_DAYS = 7;
    private static final int PLANNING_WINDOW_DAYS = 30;

    private final GrainLotRepository lotRepository;
    private final StorageBinRepository binRepository;

    @Transactional(readOnly = true)
    public DashboardDtos.Overview overview(Long warehouseId) {
        List<StockSummaryRow> stockRows = lotRepository.summariseStockByGrainType(warehouseId);

        long totalLots = stockRows.stream().mapToLong(StockSummaryRow::lotCount).sum();
        BigDecimal totalKg = sum(stockRows.stream().map(StockSummaryRow::totalQuantityKg).toList());
        BigDecimal reservedKg = sum(stockRows.stream().map(StockSummaryRow::reservedQuantityKg).toList());

        return new DashboardDtos.Overview(
                warehouseId,
                totalLots,
                totalKg,
                reservedKg,
                totalKg.subtract(reservedKg).max(BigDecimal.ZERO),
                stockRows.stream().map(DashboardDtos.StockByCommodity::from).toList(),
                riskBreakdown(warehouseId),
                expirySummary(),
                binUtilisation(warehouseId));
    }

    /**
     * Lot counts and tonnage per risk band.
     *
     * <p>Every band is present even when empty, so a client can render a fixed
     * set of tiles without special-casing gaps. Lots that have never been
     * assessed are reported separately rather than folded into LOW, because
     * "not looked at" is not the same as "looks fine".
     */
    private DashboardDtos.RiskBreakdown riskBreakdown(Long warehouseId) {
        Map<RiskLevel, DashboardDtos.RiskBand> bands = new EnumMap<>(RiskLevel.class);
        for (RiskLevel level : RiskLevel.values()) {
            bands.put(level, new DashboardDtos.RiskBand(level, 0, BigDecimal.ZERO));
        }

        long unassessedLots = 0;
        BigDecimal unassessedKg = BigDecimal.ZERO;

        for (Object[] row : lotRepository.countByRiskLevel(warehouseId)) {
            RiskLevel level = (RiskLevel) row[0];
            long count = ((Number) row[1]).longValue();
            BigDecimal quantity = (BigDecimal) row[2];

            if (level == null) {
                unassessedLots = count;
                unassessedKg = quantity;
            } else {
                bands.put(level, new DashboardDtos.RiskBand(level, count, quantity));
            }
        }

        List<DashboardDtos.RiskBand> ordered = new ArrayList<>(bands.values());
        DashboardDtos.RiskBand high = bands.get(RiskLevel.HIGH);
        DashboardDtos.RiskBand critical = bands.get(RiskLevel.CRITICAL);

        return new DashboardDtos.RiskBreakdown(
                ordered,
                unassessedLots,
                unassessedKg,
                high.lotCount() + critical.lotCount(),
                high.quantityKg().add(critical.quantityKg()));
    }

    private DashboardDtos.ExpirySummary expirySummary() {
        LocalDate today = LocalDate.now();

        List<GrainLot> expired = lotRepository.findExpiringBetween(today.minusYears(5), today.minusDays(1));
        List<GrainLot> urgent = lotRepository.findExpiringBetween(today, today.plusDays(URGENT_WINDOW_DAYS));
        List<GrainLot> planning = lotRepository.findExpiringBetween(
                today, today.plusDays(PLANNING_WINDOW_DAYS));

        return new DashboardDtos.ExpirySummary(
                expired.size(),
                sum(expired.stream().map(GrainLot::getQuantityKg).toList()),
                URGENT_WINDOW_DAYS,
                urgent.size(),
                sum(urgent.stream().map(GrainLot::getQuantityKg).toList()),
                PLANNING_WINDOW_DAYS,
                planning.size(),
                sum(planning.stream().map(GrainLot::getQuantityKg).toList()));
    }

    private DashboardDtos.BinUtilisation binUtilisation(Long warehouseId) {
        List<StorageBin> bins = warehouseId != null
                ? binRepository.findAllByWarehouseIdOrderByCodeAsc(warehouseId)
                : binRepository.findAll();

        BigDecimal capacity = sum(bins.stream().map(StorageBin::getCapacityKg).toList());
        BigDecimal occupied = sum(bins.stream().map(StorageBin::getOccupiedKg).toList());

        BigDecimal utilisationPct = capacity.signum() == 0
                ? BigDecimal.ZERO
                : occupied.multiply(BigDecimal.valueOf(100)).divide(capacity, 2, RoundingMode.HALF_UP);

        return new DashboardDtos.BinUtilisation(
                bins.size(),
                capacity,
                occupied,
                capacity.subtract(occupied).max(BigDecimal.ZERO),
                utilisationPct,
                bins.stream()
                        .filter(bin -> bin.utilisationPct().compareTo(BigDecimal.valueOf(90)) >= 0)
                        .map(StorageBin::getCode)
                        .toList());
    }

    private BigDecimal sum(List<BigDecimal> values) {
        return values.stream()
                .filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
