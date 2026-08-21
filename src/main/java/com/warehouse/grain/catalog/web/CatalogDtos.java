package com.warehouse.grain.catalog.web;

import com.warehouse.grain.catalog.domain.BinStatus;
import com.warehouse.grain.catalog.domain.BinType;
import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.catalog.domain.StorageBin;
import com.warehouse.grain.catalog.domain.Supplier;
import com.warehouse.grain.catalog.domain.Warehouse;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public final class CatalogDtos {

    private CatalogDtos() {
    }

    // -----------------------------------------------------------------
    // Warehouse
    // -----------------------------------------------------------------

    public record WarehouseResponse(Long id, String code, String name, String location, boolean active) {

        public static WarehouseResponse from(Warehouse warehouse) {
            return new WarehouseResponse(warehouse.getId(), warehouse.getCode(), warehouse.getName(),
                    warehouse.getLocation(), warehouse.isActive());
        }
    }

    public record WarehouseRequest(
            @NotBlank @Size(max = 30) String code,
            @NotBlank @Size(max = 160) String name,
            @Size(max = 255) String location,
            Boolean active) {
    }

    // -----------------------------------------------------------------
    // Grain type
    // -----------------------------------------------------------------

    public record GrainTypeResponse(
            Long id,
            String code,
            String name,
            BigDecimal safeMoisturePct,
            BigDecimal criticalMoisturePct,
            BigDecimal safeTemperatureC,
            BigDecimal criticalTemperatureC,
            BigDecimal maxAflatoxinPpb,
            Integer defaultShelfLifeDays,
            BigDecimal testWeightKgHl,
            boolean active) {

        public static GrainTypeResponse from(GrainType type) {
            return new GrainTypeResponse(type.getId(), type.getCode(), type.getName(),
                    type.getSafeMoisturePct(), type.getCriticalMoisturePct(),
                    type.getSafeTemperatureC(), type.getCriticalTemperatureC(),
                    type.getMaxAflatoxinPpb(), type.getDefaultShelfLifeDays(),
                    type.getTestWeightKgHl(), type.isActive());
        }
    }

    public record GrainTypeRequest(
            @NotBlank @Size(max = 30) String code,
            @NotBlank @Size(max = 120) String name,
            @NotNull @DecimalMin("0.0") BigDecimal safeMoisturePct,
            @NotNull @DecimalMin("0.0") BigDecimal criticalMoisturePct,
            @NotNull BigDecimal safeTemperatureC,
            @NotNull BigDecimal criticalTemperatureC,
            @NotNull @DecimalMin("0.0") BigDecimal maxAflatoxinPpb,
            @NotNull @Min(1) Integer defaultShelfLifeDays,
            BigDecimal testWeightKgHl,
            Boolean active) {
    }

    // -----------------------------------------------------------------
    // Storage bin
    // -----------------------------------------------------------------

    public record StorageBinResponse(
            Long id,
            Long warehouseId,
            String warehouseCode,
            String code,
            String name,
            BinType binType,
            BigDecimal capacityKg,
            BigDecimal occupiedKg,
            BigDecimal availableCapacityKg,
            BigDecimal utilisationPct,
            boolean aerated,
            BinStatus status) {

        public static StorageBinResponse from(StorageBin bin) {
            return new StorageBinResponse(bin.getId(),
                    bin.getWarehouse().getId(), bin.getWarehouse().getCode(),
                    bin.getCode(), bin.getName(), bin.getBinType(),
                    bin.getCapacityKg(), bin.getOccupiedKg(),
                    bin.availableCapacityKg(), bin.utilisationPct(),
                    bin.isAerated(), bin.getStatus());
        }
    }

    public record StorageBinRequest(
            @NotNull Long warehouseId,
            @NotBlank @Size(max = 30) String code,
            @NotBlank @Size(max = 160) String name,
            @NotNull BinType binType,
            @NotNull @DecimalMin(value = "0.001", message = "capacityKg must be positive")
            BigDecimal capacityKg,
            Boolean aerated,
            BinStatus status) {
    }

    // -----------------------------------------------------------------
    // Supplier
    // -----------------------------------------------------------------

    public record SupplierResponse(
            Long id, String code, String name, String contactPerson,
            String phone, String email, String originRegion, boolean active) {

        public static SupplierResponse from(Supplier supplier) {
            return new SupplierResponse(supplier.getId(), supplier.getCode(), supplier.getName(),
                    supplier.getContactPerson(), supplier.getPhone(), supplier.getEmail(),
                    supplier.getOriginRegion(), supplier.isActive());
        }
    }

    public record SupplierRequest(
            @NotBlank @Size(max = 30) String code,
            @NotBlank @Size(max = 160) String name,
            @Size(max = 160) String contactPerson,
            @Size(max = 40) String phone,
            @Email(message = "email must be a valid address") @Size(max = 160) String email,
            @Size(max = 160) String originRegion,
            Boolean active) {
    }
}
