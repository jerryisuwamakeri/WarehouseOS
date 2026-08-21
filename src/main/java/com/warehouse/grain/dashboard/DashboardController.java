package com.warehouse.grain.dashboard;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
@Tag(name = "Dashboard", description = "Aggregated stock, risk, expiry, and capacity figures")
public class DashboardController {

    private final DashboardService dashboardService;

    @GetMapping
    @Operation(summary = "Operations overview",
            description = "Stock totals, spoilage risk bands, upcoming expiries, and bin "
                    + "utilisation. Pass warehouseId to scope everything to one site.")
    public DashboardDtos.Overview overview(@RequestParam(required = false) Long warehouseId) {
        return dashboardService.overview(warehouseId);
    }
}
