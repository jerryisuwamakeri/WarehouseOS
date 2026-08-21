package com.warehouse.grain.catalog.service;

import com.warehouse.grain.catalog.domain.BinStatus;
import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.catalog.domain.StorageBin;
import com.warehouse.grain.catalog.domain.Supplier;
import com.warehouse.grain.catalog.domain.Warehouse;
import com.warehouse.grain.catalog.repository.GrainTypeRepository;
import com.warehouse.grain.catalog.repository.StorageBinRepository;
import com.warehouse.grain.catalog.repository.SupplierRepository;
import com.warehouse.grain.catalog.repository.WarehouseRepository;
import com.warehouse.grain.catalog.web.CatalogDtos.GrainTypeRequest;
import com.warehouse.grain.catalog.web.CatalogDtos.StorageBinRequest;
import com.warehouse.grain.catalog.web.CatalogDtos.SupplierRequest;
import com.warehouse.grain.catalog.web.CatalogDtos.WarehouseRequest;
import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.common.exception.DuplicateResourceException;
import com.warehouse.grain.common.exception.ResourceNotFoundException;
import com.warehouse.grain.lot.domain.LotStatus;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/** Reference data: warehouses, storage bins, grain types, and suppliers. */
@Service
@RequiredArgsConstructor
public class CatalogService {

    private static final Set<LotStatus> CLOSED = Set.of(LotStatus.DEPLETED, LotStatus.DISPOSED);

    private final WarehouseRepository warehouseRepository;
    private final GrainTypeRepository grainTypeRepository;
    private final StorageBinRepository binRepository;
    private final SupplierRepository supplierRepository;
    private final GrainLotRepository lotRepository;

    // -----------------------------------------------------------------
    // Warehouses
    // -----------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<Warehouse> listWarehouses(boolean activeOnly) {
        return activeOnly
                ? warehouseRepository.findAllByActiveTrueOrderByNameAsc()
                : warehouseRepository.findAll();
    }

    @Transactional(readOnly = true)
    public Warehouse requireWarehouse(Long id) {
        return warehouseRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Warehouse", id));
    }

    @Transactional
    public Warehouse createWarehouse(WarehouseRequest request) {
        if (warehouseRepository.existsByCode(request.code())) {
            throw new DuplicateResourceException("Warehouse code " + request.code() + " is already in use");
        }
        Warehouse warehouse = new Warehouse();
        apply(warehouse, request);
        return warehouseRepository.save(warehouse);
    }

    @Transactional
    public Warehouse updateWarehouse(Long id, WarehouseRequest request) {
        Warehouse warehouse = requireWarehouse(id);
        if (!warehouse.getCode().equals(request.code()) && warehouseRepository.existsByCode(request.code())) {
            throw new DuplicateResourceException("Warehouse code " + request.code() + " is already in use");
        }
        apply(warehouse, request);
        return warehouse;
    }

    private void apply(Warehouse warehouse, WarehouseRequest request) {
        warehouse.setCode(request.code());
        warehouse.setName(request.name());
        warehouse.setLocation(request.location());
        warehouse.setActive(request.active() == null || request.active());
    }

    // -----------------------------------------------------------------
    // Grain types
    // -----------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<GrainType> listGrainTypes(boolean activeOnly) {
        return activeOnly
                ? grainTypeRepository.findAllByActiveTrueOrderByNameAsc()
                : grainTypeRepository.findAll();
    }

    @Transactional(readOnly = true)
    public GrainType requireGrainType(Long id) {
        return grainTypeRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Grain type", id));
    }

    @Transactional
    public GrainType createGrainType(GrainTypeRequest request) {
        if (grainTypeRepository.existsByCode(request.code())) {
            throw new DuplicateResourceException("Grain type code " + request.code() + " is already in use");
        }
        GrainType type = new GrainType();
        apply(type, request);
        return grainTypeRepository.save(type);
    }

    @Transactional
    public GrainType updateGrainType(Long id, GrainTypeRequest request) {
        GrainType type = requireGrainType(id);
        if (!type.getCode().equals(request.code()) && grainTypeRepository.existsByCode(request.code())) {
            throw new DuplicateResourceException("Grain type code " + request.code() + " is already in use");
        }
        apply(type, request);
        return type;
    }

    private void apply(GrainType type, GrainTypeRequest request) {
        if (request.criticalMoisturePct().compareTo(request.safeMoisturePct()) <= 0) {
            throw new BusinessRuleException("criticalMoisturePct must be greater than safeMoisturePct");
        }
        if (request.criticalTemperatureC().compareTo(request.safeTemperatureC()) <= 0) {
            throw new BusinessRuleException("criticalTemperatureC must be greater than safeTemperatureC");
        }
        type.setCode(request.code());
        type.setName(request.name());
        type.setSafeMoisturePct(request.safeMoisturePct());
        type.setCriticalMoisturePct(request.criticalMoisturePct());
        type.setSafeTemperatureC(request.safeTemperatureC());
        type.setCriticalTemperatureC(request.criticalTemperatureC());
        type.setMaxAflatoxinPpb(request.maxAflatoxinPpb());
        type.setDefaultShelfLifeDays(request.defaultShelfLifeDays());
        type.setTestWeightKgHl(request.testWeightKgHl());
        type.setActive(request.active() == null || request.active());
    }

    // -----------------------------------------------------------------
    // Storage bins
    // -----------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<StorageBin> listBins(Long warehouseId) {
        return warehouseId != null
                ? binRepository.findAllByWarehouseIdOrderByCodeAsc(warehouseId)
                : binRepository.findAll();
    }

    @Transactional(readOnly = true)
    public StorageBin requireBin(Long id) {
        return binRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Storage bin", id));
    }

    @Transactional
    public StorageBin createBin(StorageBinRequest request) {
        Warehouse warehouse = requireWarehouse(request.warehouseId());
        if (binRepository.existsByWarehouseIdAndCode(warehouse.getId(), request.code())) {
            throw new DuplicateResourceException("Bin code " + request.code()
                    + " is already in use in warehouse " + warehouse.getCode());
        }
        StorageBin bin = new StorageBin();
        bin.setWarehouse(warehouse);
        bin.setOccupiedKg(java.math.BigDecimal.ZERO);
        apply(bin, request);
        return binRepository.save(bin);
    }

    @Transactional
    public StorageBin updateBin(Long id, StorageBinRequest request) {
        StorageBin bin = requireBin(id);

        if (request.capacityKg().compareTo(bin.getOccupiedKg()) < 0) {
            throw new BusinessRuleException("Bin " + bin.getCode() + " currently holds "
                    + bin.getOccupiedKg().toPlainString()
                    + " kg, which exceeds the requested capacity");
        }
        if (!bin.getCode().equals(request.code())
                && binRepository.existsByWarehouseIdAndCode(bin.getWarehouse().getId(), request.code())) {
            throw new DuplicateResourceException("Bin code " + request.code()
                    + " is already in use in warehouse " + bin.getWarehouse().getCode());
        }
        apply(bin, request);
        return bin;
    }

    /**
     * Takes a bin out of service. Refused while grain is still in it, because a
     * decommissioned bin holding stock would silently strand that stock.
     */
    @Transactional
    public StorageBin changeBinStatus(Long id, BinStatus status) {
        StorageBin bin = requireBin(id);

        if (status != BinStatus.AVAILABLE && bin.getOccupiedKg().signum() > 0) {
            long lotsHeld = lotRepository.findAllByStorageBinIdAndStatusNotIn(bin.getId(), CLOSED).size();
            if (status == BinStatus.DECOMMISSIONED || status == BinStatus.MAINTENANCE) {
                throw new BusinessRuleException("Bin " + bin.getCode() + " still holds "
                        + bin.getOccupiedKg().toPlainString() + " kg across " + lotsHeld
                        + " lot(s). Move them out before setting the bin to " + status + ".");
            }
        }
        bin.setStatus(status);
        return bin;
    }

    private void apply(StorageBin bin, StorageBinRequest request) {
        bin.setCode(request.code());
        bin.setName(request.name());
        bin.setBinType(request.binType());
        bin.setCapacityKg(request.capacityKg());
        bin.setAerated(Boolean.TRUE.equals(request.aerated()));
        bin.setStatus(request.status() != null ? request.status() : BinStatus.AVAILABLE);
    }

    // -----------------------------------------------------------------
    // Suppliers
    // -----------------------------------------------------------------

    @Transactional(readOnly = true)
    public Page<Supplier> listSuppliers(String search, Pageable pageable) {
        if (search != null && !search.isBlank()) {
            return supplierRepository.findByNameContainingIgnoreCaseOrCodeContainingIgnoreCase(
                    search.trim(), search.trim(), pageable);
        }
        return supplierRepository.findAll(pageable);
    }

    @Transactional(readOnly = true)
    public Supplier requireSupplier(Long id) {
        return supplierRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Supplier", id));
    }

    @Transactional
    public Supplier createSupplier(SupplierRequest request) {
        if (supplierRepository.existsByCode(request.code())) {
            throw new DuplicateResourceException("Supplier code " + request.code() + " is already in use");
        }
        Supplier supplier = new Supplier();
        apply(supplier, request);
        return supplierRepository.save(supplier);
    }

    @Transactional
    public Supplier updateSupplier(Long id, SupplierRequest request) {
        Supplier supplier = requireSupplier(id);
        if (!supplier.getCode().equals(request.code()) && supplierRepository.existsByCode(request.code())) {
            throw new DuplicateResourceException("Supplier code " + request.code() + " is already in use");
        }
        apply(supplier, request);
        return supplier;
    }

    private void apply(Supplier supplier, SupplierRequest request) {
        supplier.setCode(request.code());
        supplier.setName(request.name());
        supplier.setContactPerson(request.contactPerson());
        supplier.setPhone(request.phone());
        supplier.setEmail(request.email());
        supplier.setOriginRegion(request.originRegion());
        supplier.setActive(request.active() == null || request.active());
    }
}
