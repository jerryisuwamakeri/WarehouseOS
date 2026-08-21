package com.warehouse.grain.catalog.web;

import com.warehouse.grain.catalog.domain.BinStatus;
import com.warehouse.grain.catalog.service.CatalogService;
import com.warehouse.grain.catalog.web.CatalogDtos.GrainTypeRequest;
import com.warehouse.grain.catalog.web.CatalogDtos.GrainTypeResponse;
import com.warehouse.grain.catalog.web.CatalogDtos.StorageBinRequest;
import com.warehouse.grain.catalog.web.CatalogDtos.StorageBinResponse;
import com.warehouse.grain.catalog.web.CatalogDtos.SupplierRequest;
import com.warehouse.grain.catalog.web.CatalogDtos.SupplierResponse;
import com.warehouse.grain.catalog.web.CatalogDtos.WarehouseRequest;
import com.warehouse.grain.catalog.web.CatalogDtos.WarehouseResponse;
import com.warehouse.grain.common.web.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Reference data. Reads are open to any authenticated user because every screen
 * needs them; writes are restricted to administrators, since changing a grain
 * type's thresholds re-grades every future inspection of that commodity.
 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
@Tag(name = "Catalog", description = "Warehouses, storage bins, grain types, and suppliers")
public class CatalogController {

    private final CatalogService catalogService;

    // -----------------------------------------------------------------
    // Warehouses
    // -----------------------------------------------------------------

    @GetMapping("/warehouses")
    @Operation(summary = "List warehouses")
    public List<WarehouseResponse> listWarehouses(
            @RequestParam(defaultValue = "true") boolean activeOnly) {
        return catalogService.listWarehouses(activeOnly).stream()
                .map(WarehouseResponse::from).toList();
    }

    @GetMapping("/warehouses/{id}")
    @Operation(summary = "Get one warehouse")
    public WarehouseResponse getWarehouse(@PathVariable Long id) {
        return WarehouseResponse.from(catalogService.requireWarehouse(id));
    }

    @PostMapping("/warehouses")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Create a warehouse")
    public WarehouseResponse createWarehouse(@Valid @RequestBody WarehouseRequest request) {
        return WarehouseResponse.from(catalogService.createWarehouse(request));
    }

    @PutMapping("/warehouses/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Update a warehouse")
    public WarehouseResponse updateWarehouse(@PathVariable Long id,
                                             @Valid @RequestBody WarehouseRequest request) {
        return WarehouseResponse.from(catalogService.updateWarehouse(id, request));
    }

    // -----------------------------------------------------------------
    // Grain types
    // -----------------------------------------------------------------

    @GetMapping("/grain-types")
    @Operation(summary = "List grain types with their safe and critical thresholds")
    public List<GrainTypeResponse> listGrainTypes(
            @RequestParam(defaultValue = "true") boolean activeOnly) {
        return catalogService.listGrainTypes(activeOnly).stream()
                .map(GrainTypeResponse::from).toList();
    }

    @GetMapping("/grain-types/{id}")
    @Operation(summary = "Get one grain type")
    public GrainTypeResponse getGrainType(@PathVariable Long id) {
        return GrainTypeResponse.from(catalogService.requireGrainType(id));
    }

    @PostMapping("/grain-types")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Create a grain type")
    public GrainTypeResponse createGrainType(@Valid @RequestBody GrainTypeRequest request) {
        return GrainTypeResponse.from(catalogService.createGrainType(request));
    }

    @PutMapping("/grain-types/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Update a grain type. Affects grading and risk scoring from the next run onwards.")
    public GrainTypeResponse updateGrainType(@PathVariable Long id,
                                             @Valid @RequestBody GrainTypeRequest request) {
        return GrainTypeResponse.from(catalogService.updateGrainType(id, request));
    }

    // -----------------------------------------------------------------
    // Storage bins
    // -----------------------------------------------------------------

    @GetMapping("/storage-bins")
    @Operation(summary = "List storage bins with current utilisation")
    public List<StorageBinResponse> listBins(@RequestParam(required = false) Long warehouseId) {
        return catalogService.listBins(warehouseId).stream()
                .map(StorageBinResponse::from).toList();
    }

    @GetMapping("/storage-bins/{id}")
    @Operation(summary = "Get one storage bin")
    public StorageBinResponse getBin(@PathVariable Long id) {
        return StorageBinResponse.from(catalogService.requireBin(id));
    }

    @PostMapping("/storage-bins")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER')")
    @Operation(summary = "Create a storage bin")
    public StorageBinResponse createBin(@Valid @RequestBody StorageBinRequest request) {
        return StorageBinResponse.from(catalogService.createBin(request));
    }

    @PutMapping("/storage-bins/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER')")
    @Operation(summary = "Update a storage bin")
    public StorageBinResponse updateBin(@PathVariable Long id,
                                        @Valid @RequestBody StorageBinRequest request) {
        return StorageBinResponse.from(catalogService.updateBin(id, request));
    }

    @PutMapping("/storage-bins/{id}/status")
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER')")
    @Operation(summary = "Change bin status. Refused while the bin still holds grain.")
    public StorageBinResponse changeBinStatus(@PathVariable Long id, @RequestParam BinStatus status) {
        return StorageBinResponse.from(catalogService.changeBinStatus(id, status));
    }

    // -----------------------------------------------------------------
    // Suppliers
    // -----------------------------------------------------------------

    @GetMapping("/suppliers")
    @Operation(summary = "List or search suppliers")
    public PageResponse<SupplierResponse> listSuppliers(
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20, sort = "name") Pageable pageable) {
        return PageResponse.from(catalogService.listSuppliers(search, pageable), SupplierResponse::from);
    }

    @GetMapping("/suppliers/{id}")
    @Operation(summary = "Get one supplier")
    public SupplierResponse getSupplier(@PathVariable Long id) {
        return SupplierResponse.from(catalogService.requireSupplier(id));
    }

    @PostMapping("/suppliers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER')")
    @Operation(summary = "Create a supplier")
    public SupplierResponse createSupplier(@Valid @RequestBody SupplierRequest request) {
        return SupplierResponse.from(catalogService.createSupplier(request));
    }

    @PutMapping("/suppliers/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER')")
    @Operation(summary = "Update a supplier")
    public SupplierResponse updateSupplier(@PathVariable Long id,
                                           @Valid @RequestBody SupplierRequest request) {
        return SupplierResponse.from(catalogService.updateSupplier(id, request));
    }
}
