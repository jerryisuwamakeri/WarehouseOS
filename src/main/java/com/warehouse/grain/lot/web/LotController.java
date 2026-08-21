package com.warehouse.grain.lot.web;

import com.warehouse.grain.common.web.PageResponse;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.LotStatus;
import com.warehouse.grain.lot.service.LotCommands.AdjustmentCommand;
import com.warehouse.grain.lot.service.LotCommands.DisposalCommand;
import com.warehouse.grain.lot.service.LotCommands.IntakeCommand;
import com.warehouse.grain.lot.service.LotCommands.SplitCommand;
import com.warehouse.grain.lot.service.LotCommands.StatusChangeCommand;
import com.warehouse.grain.lot.service.LotCommands.TransferCommand;
import com.warehouse.grain.lot.service.LotSearchCriteria;
import com.warehouse.grain.lot.service.LotService;
import com.warehouse.grain.lot.web.LotDtos.LotDetailResponse;
import com.warehouse.grain.lot.web.LotDtos.LotSummaryResponse;
import com.warehouse.grain.lot.web.LotDtos.StockSummaryResponse;
import com.warehouse.grain.spoilage.domain.RiskLevel;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;

/**
 * Grain lots: the inventory itself, and every operation that changes it.
 *
 * <p>Reads are open to any authenticated user. Operations that move or write
 * off stock are restricted to warehouse managers and administrators.
 */
@RestController
@RequestMapping("/api/lots")
@RequiredArgsConstructor
@Tag(name = "Lots", description = "Lot tracking, intake, transfers, adjustments, and disposal")
public class LotController {

    private static final String WAREHOUSE_WRITE = "hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER')";

    private final LotService lotService;

    // -----------------------------------------------------------------
    // Queries
    // -----------------------------------------------------------------

    @GetMapping
    @Operation(summary = "Search inventory",
            description = "All filters are optional. Depleted and disposed lots are hidden "
                    + "unless excludeClosed is set to false.")
    public PageResponse<LotSummaryResponse> search(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) Long grainTypeId,
            @RequestParam(required = false) Long warehouseId,
            @RequestParam(required = false) Long storageBinId,
            @RequestParam(required = false) Long supplierId,
            @RequestParam(required = false) LotStatus status,
            @RequestParam(required = false) GrainGrade grade,
            @RequestParam(required = false) RiskLevel riskLevel,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate intakeFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate intakeTo,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expiringBefore,
            @RequestParam(required = false) Boolean excludeClosed,
            @PageableDefault(size = 25, sort = "intakeDate") Pageable pageable) {

        LotSearchCriteria criteria = new LotSearchCriteria(search, grainTypeId, warehouseId,
                storageBinId, supplierId, status, grade, riskLevel,
                intakeFrom, intakeTo, expiringBefore, excludeClosed);

        return PageResponse.from(lotService.search(criteria, pageable), LotSummaryResponse::from);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get one lot in full")
    public LotDetailResponse get(@PathVariable Long id) {
        return LotDetailResponse.from(lotService.requireLot(id));
    }

    @GetMapping("/by-code/{lotCode}")
    @Operation(summary = "Get a lot by the code printed on its bin card")
    public LotDetailResponse getByCode(@PathVariable String lotCode) {
        return LotDetailResponse.from(lotService.requireLotByCode(lotCode));
    }

    @GetMapping("/stock-summary")
    @Operation(summary = "Stock totals per commodity")
    public List<StockSummaryResponse> stockSummary(@RequestParam(required = false) Long warehouseId) {
        return lotService.stockByGrainType(warehouseId).stream()
                .map(StockSummaryResponse::from).toList();
    }

    @GetMapping("/expiring")
    @Operation(summary = "Lots reaching their expiry date within the given window",
            description = "Ordered by expiry date, so the list doubles as a FEFO dispatch queue.")
    public List<LotSummaryResponse> expiring(@RequestParam(defaultValue = "30") int withinDays) {
        return lotService.expiringWithin(withinDays).stream()
                .map(LotSummaryResponse::from).toList();
    }

    // -----------------------------------------------------------------
    // Operations
    // -----------------------------------------------------------------

    @PostMapping("/intake")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(WAREHOUSE_WRITE)
    @Operation(summary = "Receive a delivery as a new lot",
            description = "The lot is created in quarantine and becomes pickable once a quality "
                    + "inspection grades it. Supplying moisture and temperature here sets a "
                    + "condition-aware expiry date instead of a flat shelf life.")
    public LotDetailResponse intake(@Valid @RequestBody IntakeCommand command) {
        return detailOf(lotService.intake(command));
    }

    @PostMapping("/{id}/transfer")
    @PreAuthorize(WAREHOUSE_WRITE)
    @Operation(summary = "Move a whole lot to another bin")
    public LotDetailResponse transfer(@PathVariable Long id,
                                      @Valid @RequestBody TransferCommand command) {
        return detailOf(lotService.transfer(id, command));
    }

    @PostMapping("/{id}/split")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(WAREHOUSE_WRITE)
    @Operation(summary = "Split a quantity out into a new child lot",
            description = "Use this when only part of a lot needs to move, ship, or be quarantined "
                    + "separately. The child inherits provenance, condition, and grade.")
    public LotDetailResponse split(@PathVariable Long id, @Valid @RequestBody SplitCommand command) {
        return detailOf(lotService.split(id, command));
    }

    @PostMapping("/{id}/adjust")
    @PreAuthorize(WAREHOUSE_WRITE)
    @Operation(summary = "Reconcile a lot to a counted quantity",
            description = "A shortfall is recorded as shrinkage; a surplus as an adjustment.")
    public LotDetailResponse adjust(@PathVariable Long id,
                                    @Valid @RequestBody AdjustmentCommand command) {
        return detailOf(lotService.adjust(id, command));
    }

    @PostMapping("/{id}/dispose")
    @PreAuthorize(WAREHOUSE_WRITE)
    @Operation(summary = "Write off part or all of a lot")
    public LotDetailResponse dispose(@PathVariable Long id,
                                     @Valid @RequestBody DisposalCommand command) {
        return detailOf(lotService.dispose(id, command));
    }

    @PostMapping("/{id}/hold")
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER', 'QUALITY_INSPECTOR')")
    @Operation(summary = "Freeze a lot so it cannot be allocated")
    public LotDetailResponse hold(@PathVariable Long id,
                                  @Valid @RequestBody StatusChangeCommand command) {
        return detailOf(lotService.hold(id, command));
    }

    @PostMapping("/{id}/release")
    @PreAuthorize("hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER', 'QUALITY_INSPECTOR')")
    @Operation(summary = "Clear a quarantined or held lot for picking",
            description = "Refused unless the lot has been graded, and never allowed for a "
                    + "lot graded REJECT.")
    public LotDetailResponse release(@PathVariable Long id,
                                     @Valid @RequestBody StatusChangeCommand command) {
        return detailOf(lotService.release(id, command));
    }

    /**
     * Re-reads a lot through the detail fetch before mapping it.
     *
     * <p>Write operations commit before the response is built, and
     * open-session-in-view is off, so the associations a detail response names
     * have to be loaded explicitly rather than left to lazy initialisation.
     */
    private LotDetailResponse detailOf(com.warehouse.grain.lot.domain.GrainLot lot) {
        return LotDetailResponse.from(lotService.requireLot(lot.getId()));
    }
}
