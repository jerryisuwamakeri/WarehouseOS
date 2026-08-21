package com.warehouse.grain.dispatch.web;

import com.warehouse.grain.common.exception.ResourceNotFoundException;
import com.warehouse.grain.common.web.PageResponse;
import com.warehouse.grain.dispatch.domain.AllocationStatus;
import com.warehouse.grain.dispatch.domain.DispatchAllocation;
import com.warehouse.grain.dispatch.domain.DispatchOrder;
import com.warehouse.grain.dispatch.domain.DispatchStatus;
import com.warehouse.grain.dispatch.domain.PickingStrategy;
import com.warehouse.grain.dispatch.service.DispatchService;
import com.warehouse.grain.dispatch.service.DispatchService.AllocationOutcome;
import com.warehouse.grain.dispatch.service.DispatchService.CreateOrderCommand;
import com.warehouse.grain.dispatch.service.DispatchService.DispatchCommand;
import com.warehouse.grain.dispatch.service.DispatchService.DispatchLine;
import com.warehouse.grain.dispatch.service.DispatchService.PickListPreview;
import com.warehouse.grain.dispatch.service.DispatchService.PreviewRequest;
import com.warehouse.grain.dispatch.service.PickListPlanner.PickLine;
import com.warehouse.grain.lot.domain.GrainGrade;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Dispatch orders and FIFO/FEFO pick lists.
 *
 * <p>The flow is: create an order, allocate against it to reserve stock, then
 * dispatch to ship what is reserved. {@code /pick-list-preview} runs the same
 * planner without reserving anything, which is the quickest way to compare FIFO
 * against FEFO or to answer whether an order can be filled at all.
 */
@RestController
@RequestMapping("/api/dispatch-orders")
@RequiredArgsConstructor
@Tag(name = "Dispatch", description = "Dispatch orders, FIFO/FEFO allocation, and shipping")
public class DispatchController {

    private static final String DISPATCH_WRITE = "hasAnyRole('ADMIN', 'WAREHOUSE_MANAGER')";

    private final DispatchService dispatchService;

    @GetMapping
    @Operation(summary = "List dispatch orders")
    public PageResponse<OrderResponse> list(
            @RequestParam(defaultValue = "true") boolean openOnly,
            @PageableDefault(size = 25) Pageable pageable) {
        return PageResponse.from(
                openOnly ? dispatchService.listOpen(pageable) : dispatchService.listAll(pageable),
                OrderResponse::from);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get one order with its pick list")
    public OrderDetailResponse get(@PathVariable Long id) {
        DispatchOrder order = dispatchService.findWithAllocations(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Dispatch order", id));
        return OrderDetailResponse.from(order);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(DISPATCH_WRITE)
    @Operation(summary = "Create a dispatch order",
            description = "Created in DRAFT. No stock is committed until you call allocate.")
    public OrderResponse create(@Valid @RequestBody CreateOrderRequest request) {
        return OrderResponse.from(dispatchService.createOrder(request.toCommand()));
    }

    @PostMapping("/{id}/allocate")
    @PreAuthorize(DISPATCH_WRITE)
    @Operation(summary = "Build a pick list and reserve stock",
            description = "Picks by the order's strategy, reserving only what is still outstanding. "
                    + "Safe to re-run when more stock arrives. Reports any shortfall rather than failing.")
    public AllocationResponse allocate(@PathVariable Long id) {
        AllocationOutcome outcome = dispatchService.allocate(id);
        return new AllocationResponse(
                detailOf(outcome.order().getId()),
                outcome.allocatedKg(),
                outcome.shortfallKg(),
                outcome.lotsPicked(),
                outcome.shortfallKg().signum() == 0);
    }

    @PostMapping("/{id}/dispatch")
    @PreAuthorize(DISPATCH_WRITE)
    @Operation(summary = "Ship reserved stock",
            description = "With no lines given, ships everything currently reserved. Name lines to "
                    + "ship a partial load.")
    public OrderDetailResponse dispatch(@PathVariable Long id,
                                        @Valid @RequestBody(required = false) DispatchRequest request) {
        DispatchCommand command = request != null
                ? request.toCommand()
                : new DispatchCommand(null, null);
        return detailOf(dispatchService.dispatch(id, command).getId());
    }

    @PostMapping("/{id}/release")
    @PreAuthorize(DISPATCH_WRITE)
    @Operation(summary = "Give undispatched reservations back to their lots")
    public OrderDetailResponse release(@PathVariable Long id,
                                       @Valid @RequestBody ReasonRequest request) {
        return detailOf(dispatchService.releaseAllocations(id, request.reason()).getId());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(DISPATCH_WRITE)
    @Operation(summary = "Cancel an order that has not shipped anything")
    public OrderDetailResponse cancel(@PathVariable Long id, @Valid @RequestBody ReasonRequest request) {
        return detailOf(dispatchService.cancel(id, request.reason()).getId());
    }

    @PostMapping("/pick-list-preview")
    @Operation(summary = "Plan a pick list without reserving anything",
            description = "Runs the FIFO or FEFO planner and reports which lots would be drawn on "
                    + "and how much of the request could be covered.")
    public PickListPreviewResponse preview(@Valid @RequestBody PreviewPickListRequest request) {
        return PickListPreviewResponse.from(dispatchService.previewPickList(request.toRequest()));
    }

    /**
     * Reloads an order with its pick list before mapping it.
     *
     * <p>Write operations commit before the response is built and
     * open-session-in-view is off, so the allocation graph is fetched
     * explicitly rather than left to lazy initialisation.
     */
    private OrderDetailResponse detailOf(Long orderId) {
        return OrderDetailResponse.from(dispatchService.reloadForResponse(orderId));
    }

    // -----------------------------------------------------------------
    // Requests
    // -----------------------------------------------------------------

    public record CreateOrderRequest(
            @NotNull(message = "grainTypeId is required") Long grainTypeId,
            Long warehouseId,
            @NotBlank(message = "customerName is required") @Size(max = 160) String customerName,
            @NotNull(message = "requestedQuantityKg is required")
            @DecimalMin(value = "0.001", message = "requestedQuantityKg must be positive")
            BigDecimal requestedQuantityKg,
            PickingStrategy pickingStrategy,
            GrainGrade minimumGrade,
            LocalDate requiredBy) {

        CreateOrderCommand toCommand() {
            return new CreateOrderCommand(grainTypeId, warehouseId, customerName,
                    requestedQuantityKg, pickingStrategy, minimumGrade, requiredBy);
        }
    }

    public record DispatchRequest(List<DispatchLineRequest> lines, Instant occurredAt) {

        DispatchCommand toCommand() {
            List<DispatchLine> mapped = lines == null ? null
                    : lines.stream().map(DispatchLineRequest::toLine).toList();
            return new DispatchCommand(mapped, occurredAt);
        }
    }

    public record DispatchLineRequest(
            @NotNull(message = "allocationId is required") Long allocationId,
            @NotNull(message = "quantityKg is required")
            @DecimalMin(value = "0.001", message = "quantityKg must be positive") BigDecimal quantityKg) {

        DispatchLine toLine() {
            return new DispatchLine(allocationId, quantityKg);
        }
    }

    public record ReasonRequest(
            @NotBlank(message = "reason is required") @Size(max = 500) String reason) {
    }

    public record PreviewPickListRequest(
            @NotNull(message = "grainTypeId is required") Long grainTypeId,
            Long warehouseId,
            @NotNull(message = "quantityKg is required")
            @DecimalMin(value = "0.001", message = "quantityKg must be positive") BigDecimal quantityKg,
            PickingStrategy strategy,
            GrainGrade minimumGrade,
            boolean includeExpired) {

        PreviewRequest toRequest() {
            return new PreviewRequest(grainTypeId, warehouseId, quantityKg,
                    strategy, minimumGrade, includeExpired);
        }
    }

    // -----------------------------------------------------------------
    // Responses
    // -----------------------------------------------------------------

    public record OrderResponse(
            Long id,
            String orderCode,
            Long grainTypeId,
            String grainTypeCode,
            String warehouseCode,
            String customerName,
            BigDecimal requestedQuantityKg,
            BigDecimal allocatedQuantityKg,
            BigDecimal dispatchedQuantityKg,
            BigDecimal outstandingQuantityKg,
            PickingStrategy pickingStrategy,
            GrainGrade minimumGrade,
            LocalDate requiredBy,
            DispatchStatus status) {

        public static OrderResponse from(DispatchOrder order) {
            return new OrderResponse(
                    order.getId(),
                    order.getOrderCode(),
                    order.getGrainType().getId(),
                    order.getGrainType().getCode(),
                    order.getWarehouse() != null ? order.getWarehouse().getCode() : null,
                    order.getCustomerName(),
                    order.getRequestedQuantityKg(),
                    order.getAllocatedQuantityKg(),
                    order.getDispatchedQuantityKg(),
                    order.outstandingQuantityKg(),
                    order.getPickingStrategy(),
                    order.getMinimumGrade(),
                    order.getRequiredBy(),
                    order.getStatus());
        }
    }

    public record OrderDetailResponse(OrderResponse order, List<AllocationResponseLine> allocations) {

        public static OrderDetailResponse from(DispatchOrder order) {
            return new OrderDetailResponse(
                    OrderResponse.from(order),
                    order.getAllocations().stream().map(AllocationResponseLine::from).toList());
        }
    }

    public record AllocationResponseLine(
            Long id,
            int pickSequence,
            Long lotId,
            String lotCode,
            String storageBinCode,
            GrainGrade grade,
            LocalDate intakeDate,
            LocalDate expiryDate,
            BigDecimal allocatedQuantityKg,
            BigDecimal dispatchedQuantityKg,
            BigDecimal outstandingQuantityKg,
            AllocationStatus status) {

        public static AllocationResponseLine from(DispatchAllocation allocation) {
            return new AllocationResponseLine(
                    allocation.getId(),
                    allocation.getPickSequence(),
                    allocation.getGrainLot().getId(),
                    allocation.getGrainLot().getLotCode(),
                    allocation.getGrainLot().getStorageBin() != null
                            ? allocation.getGrainLot().getStorageBin().getCode() : null,
                    allocation.getGrainLot().getGrade(),
                    allocation.getGrainLot().getIntakeDate(),
                    allocation.getGrainLot().getExpiryDate(),
                    allocation.getAllocatedQuantityKg(),
                    allocation.getDispatchedQuantityKg(),
                    allocation.outstandingQuantityKg(),
                    allocation.getStatus());
        }
    }

    /** @param shortfallKg how much of the order is still unallocated */
    public record AllocationResponse(
            OrderDetailResponse order,
            BigDecimal allocatedKg,
            BigDecimal shortfallKg,
            int lotsPicked,
            boolean fullyAllocated) {

        public static AllocationResponse from(AllocationOutcome outcome) {
            return new AllocationResponse(
                    OrderDetailResponse.from(outcome.order()),
                    outcome.allocatedKg(),
                    outcome.shortfallKg(),
                    outcome.lotsPicked(),
                    outcome.shortfallKg().signum() == 0);
        }
    }

    public record PickListPreviewResponse(
            List<PreviewLine> lines,
            BigDecimal coverableQuantityKg,
            BigDecimal shortfallKg,
            boolean fullyCoverable) {

        public static PickListPreviewResponse from(PickListPreview preview) {
            return new PickListPreviewResponse(
                    preview.lines().stream().map(PreviewLine::from).toList(),
                    preview.coverableQuantityKg(),
                    preview.shortfallKg(),
                    preview.shortfallKg().signum() == 0);
        }
    }

    public record PreviewLine(
            int pickSequence,
            Long lotId,
            String lotCode,
            String storageBinCode,
            GrainGrade grade,
            LocalDate intakeDate,
            LocalDate expiryDate,
            Integer spoilageRiskScore,
            BigDecimal quantityKg) {

        public static PreviewLine from(PickLine line) {
            return new PreviewLine(
                    line.sequence(),
                    line.lot().getId(),
                    line.lot().getLotCode(),
                    line.lot().getStorageBin() != null ? line.lot().getStorageBin().getCode() : null,
                    line.lot().getGrade(),
                    line.lot().getIntakeDate(),
                    line.lot().getExpiryDate(),
                    line.lot().getSpoilageRiskScore(),
                    line.quantityKg());
        }
    }
}
