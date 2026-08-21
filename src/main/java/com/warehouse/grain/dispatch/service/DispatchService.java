package com.warehouse.grain.dispatch.service;

import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.catalog.domain.Warehouse;
import com.warehouse.grain.catalog.repository.GrainTypeRepository;
import com.warehouse.grain.catalog.repository.WarehouseRepository;
import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.common.exception.ResourceNotFoundException;
import com.warehouse.grain.dispatch.domain.AllocationStatus;
import com.warehouse.grain.dispatch.domain.DispatchAllocation;
import com.warehouse.grain.dispatch.domain.DispatchOrder;
import com.warehouse.grain.dispatch.domain.DispatchStatus;
import com.warehouse.grain.dispatch.domain.PickingStrategy;
import com.warehouse.grain.dispatch.repository.DispatchOrderRepository;
import com.warehouse.grain.dispatch.service.PickListPlanner.PickLine;
import com.warehouse.grain.dispatch.service.PickListPlanner.PickRequest;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import com.warehouse.grain.stock.domain.MovementType;
import com.warehouse.grain.stock.service.StockLedgerService;
import com.warehouse.grain.stock.service.StockLedgerService.MovementCommand;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Dispatch orders and their pick lists.
 *
 * <p>Fulfilment is two steps on purpose. <b>Allocation</b> reserves stock
 * against specific lots without moving anything, producing a pick list that can
 * be reviewed, printed, or released. <b>Dispatch</b> turns those reservations
 * into ledger movements when the grain actually leaves. Splitting them means a
 * planning decision never silently changes physical stock.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class DispatchService {

    private static final String REFERENCE_TYPE = "DISPATCH_ORDER";
    private static final DateTimeFormatter CODE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final int MAX_ORDERS_PER_DAY = 999;

    private final DispatchOrderRepository orderRepository;
    private final GrainLotRepository lotRepository;
    private final GrainTypeRepository grainTypeRepository;
    private final WarehouseRepository warehouseRepository;
    private final PickListPlanner planner;
    private final StockLedgerService ledger;

    // -----------------------------------------------------------------
    // Orders
    // -----------------------------------------------------------------

    @Transactional
    public DispatchOrder createOrder(CreateOrderCommand command) {
        GrainType grainType = grainTypeRepository.findById(command.grainTypeId())
                .orElseThrow(() -> ResourceNotFoundException.of("Grain type", command.grainTypeId()));

        Warehouse warehouse = null;
        if (command.warehouseId() != null) {
            warehouse = warehouseRepository.findById(command.warehouseId())
                    .orElseThrow(() -> ResourceNotFoundException.of("Warehouse", command.warehouseId()));
        }
        if (command.requestedQuantityKg().signum() <= 0) {
            throw new BusinessRuleException("requestedQuantityKg must be positive");
        }
        if (command.minimumGrade() != null && !command.minimumGrade().isDispatchable()) {
            throw new BusinessRuleException("minimumGrade must be one of A, B, or C");
        }

        DispatchOrder order = new DispatchOrder();
        order.setOrderCode(nextOrderCode(LocalDate.now()));
        order.setGrainType(grainType);
        order.setWarehouse(warehouse);
        order.setCustomerName(command.customerName());
        order.setRequestedQuantityKg(command.requestedQuantityKg());
        order.setPickingStrategy(command.pickingStrategy() != null
                ? command.pickingStrategy() : PickingStrategy.FEFO);
        order.setMinimumGrade(command.minimumGrade());
        order.setRequiredBy(command.requiredBy());
        order.setStatus(DispatchStatus.DRAFT);

        DispatchOrder saved = orderRepository.save(order);
        log.info("Created dispatch order {} for {} kg of {} ({})", saved.getOrderCode(),
                command.requestedQuantityKg().toPlainString(), grainType.getCode(),
                saved.getPickingStrategy());
        return saved;
    }

    /**
     * Builds and reserves a pick list for the order's outstanding quantity.
     *
     * <p>Safe to re-run: it only ever allocates what is still outstanding, so
     * an order left short by thin stock can be topped up once more arrives.
     */
    @Transactional
    public AllocationOutcome allocate(Long orderId) {
        DispatchOrder order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ResourceNotFoundException.of("Dispatch order", orderId));

        if (!order.getStatus().allowsAllocation()) {
            throw new BusinessRuleException("Order " + order.getOrderCode() + " is "
                    + order.getStatus() + " and cannot be allocated against");
        }

        BigDecimal outstanding = order.outstandingQuantityKg();
        if (outstanding.signum() <= 0) {
            throw new BusinessRuleException("Order " + order.getOrderCode() + " is already fully allocated");
        }

        List<DispatchAllocation> existing =
                new ArrayList<>(order.getAllocations().stream()
                        .filter(allocation -> allocation.getStatus() != AllocationStatus.RELEASED)
                        .toList());
        Map<Long, DispatchAllocation> byLotId = existing.stream()
                .collect(Collectors.toMap(a -> a.getGrainLot().getId(), Function.identity(),
                        (first, second) -> first));

        int nextSequence = existing.stream()
                .mapToInt(DispatchAllocation::getPickSequence)
                .max().orElse(0) + 1;

        List<PickLine> lines = planner.plan(new PickRequest(
                order.getGrainType().getId(),
                order.getWarehouse() != null ? order.getWarehouse().getId() : null,
                outstanding,
                order.getPickingStrategy(),
                order.getMinimumGrade(),
                false,
                nextSequence,
                true), LocalDate.now());

        BigDecimal allocated = BigDecimal.ZERO;
        for (PickLine line : lines) {
            GrainLot lot = line.lot();
            lot.reserve(line.quantityKg());

            DispatchAllocation allocation = byLotId.get(lot.getId());
            if (allocation != null) {
                // Same lot picked again on a re-run: grow the existing line
                // rather than violating the one-line-per-lot constraint.
                allocation.setAllocatedQuantityKg(
                        allocation.getAllocatedQuantityKg().add(line.quantityKg()));
                allocation.refreshStatus();
            } else {
                allocation = new DispatchAllocation();
                allocation.setGrainLot(lot);
                allocation.setAllocatedQuantityKg(line.quantityKg());
                allocation.setDispatchedQuantityKg(BigDecimal.ZERO);
                allocation.setPickSequence(line.sequence());
                allocation.setStatus(AllocationStatus.RESERVED);
                order.addAllocation(allocation);
                byLotId.put(lot.getId(), allocation);
            }
            allocated = allocated.add(line.quantityKg());
        }

        order.setAllocatedQuantityKg(order.getAllocatedQuantityKg().add(allocated));
        order.refreshStatus();

        BigDecimal shortfall = order.outstandingQuantityKg();
        if (shortfall.signum() > 0) {
            log.warn("Order {} is short by {} kg after allocation; available stock is insufficient",
                    order.getOrderCode(), shortfall.toPlainString());
        }
        return new AllocationOutcome(order, allocated, shortfall, lines.size());
    }

    /**
     * Ships reserved stock.
     *
     * <p>With no lines specified, everything currently reserved on the order is
     * shipped. Naming lines allows a partial load, which is normal when a truck
     * fills before the order does.
     */
    @Transactional
    public DispatchOrder dispatch(Long orderId, DispatchCommand command) {
        DispatchOrder order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ResourceNotFoundException.of("Dispatch order", orderId));

        if (order.getStatus() == DispatchStatus.CANCELLED) {
            throw new BusinessRuleException("Order " + order.getOrderCode() + " is cancelled");
        }
        if (order.getStatus() == DispatchStatus.DISPATCHED) {
            throw new BusinessRuleException("Order " + order.getOrderCode() + " is already fully dispatched");
        }
        if (order.getAllocatedQuantityKg().signum() <= 0) {
            throw new BusinessRuleException("Order " + order.getOrderCode()
                    + " has no allocated stock. Allocate it before dispatching.");
        }

        Map<Long, BigDecimal> requestedByAllocation = command.lines() == null ? Map.of()
                : command.lines().stream().collect(Collectors.toMap(
                        DispatchLine::allocationId, DispatchLine::quantityKg,
                        BigDecimal::add));

        Instant occurredAt = command.occurredAt() != null ? command.occurredAt() : Instant.now();
        BigDecimal dispatchedTotal = BigDecimal.ZERO;

        List<DispatchAllocation> targets = order.getAllocations().stream()
                .filter(allocation -> allocation.getStatus() != AllocationStatus.RELEASED)
                .filter(allocation -> requestedByAllocation.isEmpty()
                        || requestedByAllocation.containsKey(allocation.getId()))
                .sorted(Comparator.comparingInt(DispatchAllocation::getPickSequence))
                .toList();

        if (targets.isEmpty()) {
            throw new BusinessRuleException("No matching allocations to dispatch on order "
                    + order.getOrderCode());
        }

        for (DispatchAllocation allocation : targets) {
            BigDecimal outstanding = allocation.outstandingQuantityKg();
            if (outstanding.signum() <= 0) {
                continue;
            }

            BigDecimal quantity = requestedByAllocation.isEmpty()
                    ? outstanding
                    : requestedByAllocation.get(allocation.getId()).min(outstanding);
            if (quantity.signum() <= 0) {
                continue;
            }

            GrainLot lot = lotRepository.findByIdForUpdate(allocation.getGrainLot().getId())
                    .orElseThrow(() -> ResourceNotFoundException.of(
                            "Grain lot", allocation.getGrainLot().getId()));

            // Free the reservation before reducing the balance, so the lot's
            // available quantity never dips below zero mid-operation.
            lot.releaseReservation(quantity);
            ledger.record(new MovementCommand(lot, MovementType.DISPATCH, quantity.negate(),
                    lot.getStorageBin(), null, REFERENCE_TYPE, order.getId(),
                    "Dispatched on order " + order.getOrderCode()
                            + " to " + order.getCustomerName(),
                    occurredAt));

            allocation.setDispatchedQuantityKg(allocation.getDispatchedQuantityKg().add(quantity));
            allocation.refreshStatus();
            dispatchedTotal = dispatchedTotal.add(quantity);
        }

        if (dispatchedTotal.signum() == 0) {
            throw new BusinessRuleException("Nothing left to dispatch on order " + order.getOrderCode());
        }

        order.setDispatchedQuantityKg(order.getDispatchedQuantityKg().add(dispatchedTotal));
        order.refreshStatus();

        log.info("Dispatched {} kg on order {} (status {})",
                dispatchedTotal.toPlainString(), order.getOrderCode(), order.getStatus());
        return order;
    }

    /** Gives every undispatched reservation back to its lot and returns the order to draft. */
    @Transactional
    public DispatchOrder releaseAllocations(Long orderId, String reason) {
        DispatchOrder order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ResourceNotFoundException.of("Dispatch order", orderId));

        BigDecimal released = releaseOutstanding(order);
        if (released.signum() == 0) {
            throw new BusinessRuleException("Order " + order.getOrderCode()
                    + " has no reservations to release");
        }

        order.setAllocatedQuantityKg(order.getDispatchedQuantityKg());
        order.refreshStatus();
        log.info("Released {} kg of reservations on order {}: {}",
                released.toPlainString(), order.getOrderCode(), reason);
        return order;
    }

    @Transactional
    public DispatchOrder cancel(Long orderId, String reason) {
        DispatchOrder order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> ResourceNotFoundException.of("Dispatch order", orderId));

        if (order.getStatus() == DispatchStatus.CANCELLED) {
            throw new BusinessRuleException("Order " + order.getOrderCode() + " is already cancelled");
        }
        if (order.getDispatchedQuantityKg().signum() > 0) {
            throw new BusinessRuleException("Order " + order.getOrderCode()
                    + " has already shipped " + order.getDispatchedQuantityKg().toPlainString()
                    + " kg and cannot be cancelled. Release the remaining reservations instead.");
        }

        releaseOutstanding(order);
        order.setAllocatedQuantityKg(BigDecimal.ZERO);
        order.setStatus(DispatchStatus.CANCELLED);
        log.info("Cancelled dispatch order {}: {}", order.getOrderCode(), reason);
        return order;
    }

    // -----------------------------------------------------------------
    // Queries
    // -----------------------------------------------------------------

    /**
     * Shows which lots an order would draw on, without reserving anything.
     *
     * <p>Useful for comparing FIFO against FEFO before committing, and for
     * answering "can we actually fill this?" during order taking.
     */
    @Transactional(readOnly = true)
    public PickListPreview previewPickList(PreviewRequest request) {
        GrainType grainType = grainTypeRepository.findById(request.grainTypeId())
                .orElseThrow(() -> ResourceNotFoundException.of("Grain type", request.grainTypeId()));

        List<PickLine> lines = planner.plan(new PickRequest(
                grainType.getId(),
                request.warehouseId(),
                request.quantityKg(),
                request.strategy() != null ? request.strategy() : PickingStrategy.FEFO,
                request.minimumGrade(),
                request.includeExpired(),
                1,
                false), LocalDate.now());

        BigDecimal coverable = lines.stream()
                .map(PickLine::quantityKg)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return new PickListPreview(lines, coverable,
                request.quantityKg().subtract(coverable).max(BigDecimal.ZERO));
    }

    @Transactional(readOnly = true)
    public DispatchOrder requireOrder(Long orderId) {
        return orderRepository.findById(orderId)
                .orElseThrow(() -> ResourceNotFoundException.of("Dispatch order", orderId));
    }

    @Transactional(readOnly = true)
    public Optional<DispatchOrder> findWithAllocations(Long orderId) {
        return orderRepository.findWithAllocations(orderId);
    }

    /**
     * Reloads an order with everything a response names.
     *
     * <p>Write operations commit before the response is assembled, and
     * open-session-in-view is off, so the graph is re-read rather than left to
     * lazy loading that would fail outside the transaction.
     */
    @Transactional(readOnly = true)
    public DispatchOrder reloadForResponse(Long orderId) {
        return orderRepository.findWithAllocations(orderId)
                .orElseThrow(() -> ResourceNotFoundException.of("Dispatch order", orderId));
    }

    @Transactional(readOnly = true)
    public Page<DispatchOrder> listOpen(Pageable pageable) {
        return orderRepository.findByStatusInOrderByRequiredByAsc(
                List.of(DispatchStatus.DRAFT, DispatchStatus.PARTIALLY_ALLOCATED,
                        DispatchStatus.ALLOCATED, DispatchStatus.PARTIALLY_DISPATCHED),
                pageable);
    }

    @Transactional(readOnly = true)
    public Page<DispatchOrder> listAll(Pageable pageable) {
        return orderRepository.findAllBy(pageable);
    }

    // -----------------------------------------------------------------

    private BigDecimal releaseOutstanding(DispatchOrder order) {
        BigDecimal released = BigDecimal.ZERO;

        for (DispatchAllocation allocation : order.getAllocations()) {
            BigDecimal outstanding = allocation.outstandingQuantityKg();
            if (outstanding.signum() <= 0 || allocation.getStatus() == AllocationStatus.RELEASED) {
                continue;
            }
            GrainLot lot = lotRepository.findByIdForUpdate(allocation.getGrainLot().getId())
                    .orElseThrow(() -> ResourceNotFoundException.of(
                            "Grain lot", allocation.getGrainLot().getId()));

            lot.releaseReservation(outstanding);
            allocation.setAllocatedQuantityKg(allocation.getDispatchedQuantityKg());
            allocation.setStatus(allocation.getDispatchedQuantityKg().signum() > 0
                    ? AllocationStatus.DISPATCHED
                    : AllocationStatus.RELEASED);
            released = released.add(outstanding);
        }
        return released;
    }

    private String nextOrderCode(LocalDate date) {
        String prefix = "DO-" + date.format(CODE_DATE) + "-";
        for (int sequence = 1; sequence <= MAX_ORDERS_PER_DAY; sequence++) {
            String candidate = prefix + "%03d".formatted(sequence);
            if (!orderRepository.existsByOrderCode(candidate)) {
                return candidate;
            }
        }
        throw new BusinessRuleException("More than " + MAX_ORDERS_PER_DAY
                + " dispatch orders already exist for " + date);
    }

    // -----------------------------------------------------------------
    // Value types
    // -----------------------------------------------------------------

    public record CreateOrderCommand(
            Long grainTypeId,
            Long warehouseId,
            String customerName,
            BigDecimal requestedQuantityKg,
            PickingStrategy pickingStrategy,
            GrainGrade minimumGrade,
            LocalDate requiredBy) {
    }

    /** One line of a partial dispatch. */
    public record DispatchLine(Long allocationId, BigDecimal quantityKg) {
    }

    /** @param lines null or empty to dispatch everything currently reserved */
    public record DispatchCommand(List<DispatchLine> lines, Instant occurredAt) {
    }

    public record PreviewRequest(
            Long grainTypeId,
            Long warehouseId,
            BigDecimal quantityKg,
            PickingStrategy strategy,
            GrainGrade minimumGrade,
            boolean includeExpired) {
    }

    /**
     * @param shortfallKg how much of the request stock could not cover
     */
    public record PickListPreview(
            List<PickLine> lines,
            BigDecimal coverableQuantityKg,
            BigDecimal shortfallKg) {
    }

    /**
     * @param allocatedKg how much this run reserved
     * @param shortfallKg how much of the order is still unallocated afterwards
     */
    public record AllocationOutcome(
            DispatchOrder order,
            BigDecimal allocatedKg,
            BigDecimal shortfallKg,
            int lotsPicked) {
    }
}
