package com.warehouse.grain.lot.repository;

import java.math.BigDecimal;

/** Projection for per-commodity stock totals. */
public record StockSummaryRow(
        Long grainTypeId,
        String grainTypeCode,
        String grainTypeName,
        long lotCount,
        BigDecimal totalQuantityKg,
        BigDecimal reservedQuantityKg) {

    public BigDecimal availableQuantityKg() {
        return totalQuantityKg.subtract(reservedQuantityKg).max(BigDecimal.ZERO);
    }
}
