package com.warehouse.grain.lot.web;

import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.domain.LotStatus;
import com.warehouse.grain.lot.repository.StockSummaryRow;
import com.warehouse.grain.spoilage.domain.RiskLevel;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public final class LotDtos {

    private LotDtos() {
    }

    /**
     * Row shape for inventory listings.
     *
     * <p>Carries the derived figures operators actually scan for - free
     * quantity, days in store, days to expiry - so the client never has to
     * recompute them and risk drifting from the server's arithmetic.
     */
    public record LotSummaryResponse(
            Long id,
            String lotCode,
            Long grainTypeId,
            String grainTypeCode,
            String grainTypeName,
            Long warehouseId,
            String warehouseCode,
            Long storageBinId,
            String storageBinCode,
            String supplierName,
            BigDecimal quantityKg,
            BigDecimal reservedQuantityKg,
            BigDecimal availableQuantityKg,
            LocalDate intakeDate,
            LocalDate expiryDate,
            long daysInStorage,
            long daysUntilExpiry,
            boolean expired,
            LotStatus status,
            GrainGrade grade,
            BigDecimal currentMoisturePct,
            BigDecimal currentTemperatureC,
            Instant lastReadingAt,
            Integer spoilageRiskScore,
            RiskLevel spoilageRiskLevel,
            Instant lastAssessedAt) {

        public static LotSummaryResponse from(GrainLot lot) {
            LocalDate today = LocalDate.now();
            return new LotSummaryResponse(
                    lot.getId(),
                    lot.getLotCode(),
                    lot.getGrainType().getId(),
                    lot.getGrainType().getCode(),
                    lot.getGrainType().getName(),
                    lot.getWarehouse().getId(),
                    lot.getWarehouse().getCode(),
                    lot.getStorageBin() != null ? lot.getStorageBin().getId() : null,
                    lot.getStorageBin() != null ? lot.getStorageBin().getCode() : null,
                    lot.getSupplier() != null ? lot.getSupplier().getName() : null,
                    lot.getQuantityKg(),
                    lot.getReservedQuantityKg(),
                    lot.availableQuantityKg(),
                    lot.getIntakeDate(),
                    lot.getExpiryDate(),
                    lot.daysInStorage(today),
                    lot.daysUntilExpiry(today),
                    lot.isExpired(today),
                    lot.getStatus(),
                    lot.getGrade(),
                    lot.getCurrentMoisturePct(),
                    lot.getCurrentTemperatureC(),
                    lot.getLastReadingAt(),
                    lot.getSpoilageRiskScore(),
                    lot.getSpoilageRiskLevel(),
                    lot.getLastAssessedAt());
        }
    }

    /** Everything on the lot record, for the detail screen. */
    public record LotDetailResponse(
            LotSummaryResponse summary,
            BigDecimal receivedQuantityKg,
            BigDecimal shrinkagePct,
            LocalDate harvestDate,
            Long supplierId,
            String supplierCode,
            String storageBinName,
            boolean binAerated,
            String notes,
            String createdBy,
            Instant createdAt,
            String updatedBy,
            Instant updatedAt) {

        public static LotDetailResponse from(GrainLot lot) {
            return new LotDetailResponse(
                    LotSummaryResponse.from(lot),
                    lot.getReceivedQuantityKg(),
                    lot.shrinkagePct(),
                    lot.getHarvestDate(),
                    lot.getSupplier() != null ? lot.getSupplier().getId() : null,
                    lot.getSupplier() != null ? lot.getSupplier().getCode() : null,
                    lot.getStorageBin() != null ? lot.getStorageBin().getName() : null,
                    lot.getStorageBin() != null && lot.getStorageBin().isAerated(),
                    lot.getNotes(),
                    lot.getCreatedBy(),
                    lot.getCreatedAt(),
                    lot.getUpdatedBy(),
                    lot.getUpdatedAt());
        }
    }

    /** Per-commodity stock totals. */
    public record StockSummaryResponse(
            Long grainTypeId,
            String grainTypeCode,
            String grainTypeName,
            long lotCount,
            BigDecimal totalQuantityKg,
            BigDecimal reservedQuantityKg,
            BigDecimal availableQuantityKg) {

        public static StockSummaryResponse from(StockSummaryRow row) {
            return new StockSummaryResponse(row.grainTypeId(), row.grainTypeCode(), row.grainTypeName(),
                    row.lotCount(), row.totalQuantityKg(), row.reservedQuantityKg(),
                    row.availableQuantityKg());
        }
    }
}
