package com.warehouse.grain.lot.service;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Inputs accepted by {@link LotService}. */
public final class LotCommands {

    private LotCommands() {
    }

    /** Goods arriving at the weighbridge. */
    public record IntakeCommand(
            @NotNull(message = "grainTypeId is required") Long grainTypeId,
            @NotNull(message = "warehouseId is required") Long warehouseId,
            Long storageBinId,
            Long supplierId,
            @NotNull(message = "quantityKg is required")
            @DecimalMin(value = "0.001", message = "quantityKg must be positive") BigDecimal quantityKg,
            @PastOrPresent(message = "harvestDate cannot be in the future") LocalDate harvestDate,
            LocalDate intakeDate,
            BigDecimal moisturePct,
            BigDecimal temperatureC,
            @Size(max = 1000) String notes) {
    }

    /** Moves a whole lot to another bin. */
    public record TransferCommand(
            @NotNull(message = "toBinId is required") Long toBinId,
            @Size(max = 500) String reason) {
    }

    /** Splits part of a lot into a new child lot. */
    public record SplitCommand(
            @NotNull(message = "quantityKg is required")
            @DecimalMin(value = "0.001", message = "quantityKg must be positive") BigDecimal quantityKg,
            Long toBinId,
            @Size(max = 500) String reason) {
    }

    /** Corrects a lot's quantity after a physical count. */
    public record AdjustmentCommand(
            @NotNull(message = "countedQuantityKg is required")
            @DecimalMin(value = "0", message = "countedQuantityKg cannot be negative")
            BigDecimal countedQuantityKg,
            @NotNull(message = "reason is required")
            @Size(min = 3, max = 500, message = "reason must explain the adjustment") String reason) {
    }

    /** Writes off part or all of a lot. */
    public record DisposalCommand(
            @NotNull(message = "quantityKg is required")
            @DecimalMin(value = "0.001", message = "quantityKg must be positive") BigDecimal quantityKg,
            @NotNull(message = "reason is required")
            @Size(min = 3, max = 500, message = "reason must explain the disposal") String reason) {
    }

    /** Puts a lot on hold or releases it back to available. */
    public record StatusChangeCommand(
            @NotNull(message = "reason is required")
            @Size(min = 3, max = 500) String reason) {
    }
}
