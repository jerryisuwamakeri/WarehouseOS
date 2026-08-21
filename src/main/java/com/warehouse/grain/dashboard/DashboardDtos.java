package com.warehouse.grain.dashboard;

import com.warehouse.grain.lot.repository.StockSummaryRow;
import com.warehouse.grain.spoilage.domain.RiskLevel;

import java.math.BigDecimal;
import java.util.List;

public final class DashboardDtos {

    private DashboardDtos() {
    }

    /** @param warehouseId null when the figures span every site */
    public record Overview(
            Long warehouseId,
            long totalLots,
            BigDecimal totalQuantityKg,
            BigDecimal reservedQuantityKg,
            BigDecimal availableQuantityKg,
            List<StockByCommodity> stockByCommodity,
            RiskBreakdown risk,
            ExpirySummary expiry,
            BinUtilisation bins) {
    }

    public record StockByCommodity(
            Long grainTypeId,
            String grainTypeCode,
            String grainTypeName,
            long lotCount,
            BigDecimal totalQuantityKg,
            BigDecimal availableQuantityKg) {

        public static StockByCommodity from(StockSummaryRow row) {
            return new StockByCommodity(row.grainTypeId(), row.grainTypeCode(), row.grainTypeName(),
                    row.lotCount(), row.totalQuantityKg(), row.availableQuantityKg());
        }
    }

    /**
     * @param unassessedLots  lots never scored; reported apart from LOW because
     *                        "not looked at" is not the same as "looks fine"
     * @param needsActionLots HIGH and CRITICAL combined, the number worth acting on
     */
    public record RiskBreakdown(
            List<RiskBand> bands,
            long unassessedLots,
            BigDecimal unassessedQuantityKg,
            long needsActionLots,
            BigDecimal needsActionQuantityKg) {
    }

    public record RiskBand(RiskLevel level, long lotCount, BigDecimal quantityKg) {
    }

    public record ExpirySummary(
            long expiredLots,
            BigDecimal expiredQuantityKg,
            int urgentWindowDays,
            long expiringUrgentLots,
            BigDecimal expiringUrgentQuantityKg,
            int planningWindowDays,
            long expiringPlanningLots,
            BigDecimal expiringPlanningQuantityKg) {
    }

    /** @param nearlyFullBinCodes bins at 90 percent or more, where intake will start failing */
    public record BinUtilisation(
            int binCount,
            BigDecimal totalCapacityKg,
            BigDecimal occupiedKg,
            BigDecimal freeCapacityKg,
            BigDecimal utilisationPct,
            List<String> nearlyFullBinCodes) {
    }
}
