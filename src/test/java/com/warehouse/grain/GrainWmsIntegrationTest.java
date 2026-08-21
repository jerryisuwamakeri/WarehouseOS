package com.warehouse.grain;

import com.warehouse.grain.catalog.domain.StorageBin;
import com.warehouse.grain.catalog.repository.GrainTypeRepository;
import com.warehouse.grain.catalog.repository.StorageBinRepository;
import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.condition.service.ConditionReadingService;
import com.warehouse.grain.condition.service.ConditionReadingService.RecordReadingCommand;
import com.warehouse.grain.dispatch.domain.AllocationStatus;
import com.warehouse.grain.dispatch.domain.DispatchOrder;
import com.warehouse.grain.dispatch.domain.DispatchStatus;
import com.warehouse.grain.dispatch.domain.PickingStrategy;
import com.warehouse.grain.dispatch.service.DispatchService;
import com.warehouse.grain.dispatch.service.DispatchService.AllocationOutcome;
import com.warehouse.grain.dispatch.service.DispatchService.CreateOrderCommand;
import com.warehouse.grain.dispatch.service.DispatchService.DispatchCommand;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.domain.LotStatus;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import com.warehouse.grain.lot.service.LotCommands.AdjustmentCommand;
import com.warehouse.grain.lot.service.LotCommands.DisposalCommand;
import com.warehouse.grain.lot.service.LotCommands.IntakeCommand;
import com.warehouse.grain.lot.service.LotCommands.SplitCommand;
import com.warehouse.grain.lot.service.LotCommands.TransferCommand;
import com.warehouse.grain.lot.service.LotService;
import com.warehouse.grain.quality.domain.InspectionType;
import com.warehouse.grain.quality.service.QualityInspectionService;
import com.warehouse.grain.quality.service.QualityInspectionService.InspectionOutcome;
import com.warehouse.grain.quality.service.QualityInspectionService.RecordInspectionCommand;
import com.warehouse.grain.stock.domain.MovementType;
import com.warehouse.grain.stock.domain.StockMovement;
import com.warehouse.grain.stock.repository.StockMovementRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end tests over the real services and a real MySQL schema.
 *
 * <p>These cover what the unit tests cannot: that quantity changes, bin
 * occupancy, and the ledger stay in agreement, and that reservations behave
 * correctly across allocation and dispatch.
 *
 * <p>Each test runs in a transaction that is rolled back afterwards, so the
 * seeded reference data from the Flyway migrations is the only starting state.
 *
 * <p>Requires a reachable MySQL instance; see {@code application-test.yml}.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class GrainWmsIntegrationTest {

    private static final BigDecimal SAFE_MOISTURE = new BigDecimal("13.0");
    private static final BigDecimal SAFE_TEMPERATURE = new BigDecimal("18.0");

    @Autowired private LotService lotService;
    @Autowired private QualityInspectionService inspectionService;
    @Autowired private ConditionReadingService readingService;
    @Autowired private DispatchService dispatchService;
    @Autowired private GrainLotRepository lotRepository;
    @Autowired private GrainTypeRepository grainTypeRepository;
    @Autowired private StorageBinRepository binRepository;
    @Autowired private StockMovementRepository movementRepository;

    private Long maizeId;
    private Long warehouseId;
    private StorageBin siloA1;
    private StorageBin siloA2;

    @BeforeEach
    void setUp() {
        maizeId = grainTypeRepository.findByCode("MAIZE").orElseThrow().getId();
        siloA1 = binRepository.findAll().stream()
                .filter(bin -> bin.getCode().equals("SILO-A1")).findFirst().orElseThrow();
        siloA2 = binRepository.findAll().stream()
                .filter(bin -> bin.getCode().equals("SILO-A2")).findFirst().orElseThrow();
        warehouseId = siloA1.getWarehouse().getId();
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("intake")
    class Intake {

        @Test
        @DisplayName("creates a quarantined lot, a ledger entry, and bin occupancy that agree")
        void intakeKeepsEverythingInStep() {
            BigDecimal occupancyBefore = siloA1.getOccupiedKg();

            GrainLot lot = receive(new BigDecimal("50000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);

            assertThat(lot.getStatus()).isEqualTo(LotStatus.IN_QUARANTINE);
            assertThat(lot.getGrade()).isEqualTo(GrainGrade.UNGRADED);
            assertThat(lot.getQuantityKg()).isEqualByComparingTo("50000");
            assertThat(lot.getReceivedQuantityKg()).isEqualByComparingTo("50000");

            assertThat(siloA1.getOccupiedKg())
                    .isEqualByComparingTo(occupancyBefore.add(new BigDecimal("50000")));

            List<StockMovement> ledger = movements(lot);
            assertThat(ledger).hasSize(1);
            assertThat(ledger.get(0).getMovementType()).isEqualTo(MovementType.INTAKE);
            assertThat(ledger.get(0).getBalanceAfterKg()).isEqualByComparingTo("50000");
        }

        @Test
        @DisplayName("a lot code carries the commodity and the intake date")
        void lotCodeIsReadable() {
            LocalDate intakeDate = LocalDate.now().minusDays(3);
            GrainLot lot = lotService.intake(new IntakeCommand(
                    maizeId, warehouseId, siloA1.getId(), null,
                    new BigDecimal("1000"), null, intakeDate,
                    SAFE_MOISTURE, SAFE_TEMPERATURE, null));

            assertThat(lot.getLotCode())
                    .startsWith("MAIZE-" + intakeDate.toString().replace("-", ""));
        }

        @Test
        @DisplayName("wet grain gets a nearer expiry date than dry grain received the same day")
        void expiryReflectsCondition() {
            GrainLot dry = receive(new BigDecimal("10000"), 0,
                    new BigDecimal("12.5"), new BigDecimal("17.0"));
            GrainLot wet = receive(new BigDecimal("10000"), 0,
                    new BigDecimal("16.0"), new BigDecimal("28.0"));

            assertThat(wet.getExpiryDate()).isBefore(dry.getExpiryDate());
        }

        @Test
        @DisplayName("intake beyond a bin's free capacity is refused")
        void capacityIsEnforced() {
            BigDecimal overCapacity = siloA1.availableCapacityKg().add(BigDecimal.ONE);

            assertThatThrownBy(() -> receive(overCapacity, 0, SAFE_MOISTURE, SAFE_TEMPERATURE))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("free capacity");
        }

        @Test
        @DisplayName("an intake date in the future is refused")
        void futureIntakeIsRefused() {
            assertThatThrownBy(() -> lotService.intake(new IntakeCommand(
                    maizeId, warehouseId, siloA1.getId(), null,
                    new BigDecimal("1000"), null, LocalDate.now().plusDays(1),
                    SAFE_MOISTURE, SAFE_TEMPERATURE, null)))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("future");
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("inspection and grading")
    class Grading {

        @Test
        @DisplayName("a passing inspection grades the lot and releases it from quarantine")
        void passingInspectionReleasesLot() {
            GrainLot lot = receive(new BigDecimal("20000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);

            InspectionOutcome outcome = inspect(lot, "13.0", "0.4", "1.2", "0.1", "0.1", "2.0");

            assertThat(outcome.inspection().getComputedGrade()).isEqualTo(GrainGrade.A);
            assertThat(outcome.lotStatus()).isEqualTo(LotStatus.AVAILABLE);
            assertThat(outcome.statusChanged()).isTrue();
            assertThat(lot.getGrade()).isEqualTo(GrainGrade.A);
        }

        @Test
        @DisplayName("a rejected lot is put on hold rather than written off automatically")
        void rejectedLotGoesOnHold() {
            GrainLot lot = receive(new BigDecimal("20000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);

            InspectionOutcome outcome = inspect(lot, "19.0", "5.0", "9.0", "4.0", "4.0", "30.0");

            assertThat(outcome.inspection().getAssignedGrade()).isEqualTo(GrainGrade.REJECT);
            assertThat(outcome.lotStatus()).isEqualTo(LotStatus.ON_HOLD);
            assertThat(lot.getQuantityKg()).isEqualByComparingTo("20000");
        }

        @Test
        @DisplayName("a rejected lot cannot be released for picking")
        void rejectedLotCannotBeReleased() {
            GrainLot lot = receive(new BigDecimal("20000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);
            inspect(lot, "19.0", "5.0", "9.0", "4.0", "4.0", "30.0");

            assertThatThrownBy(() -> lotService.release(lot.getId(),
                    new com.warehouse.grain.lot.service.LotCommands.StatusChangeCommand(
                            "customer will take it anyway")))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("REJECT");
        }

        @Test
        @DisplayName("an override past a regulatory limit is refused")
        void overridePastHardLimitIsRefused() {
            GrainLot lot = receive(new BigDecimal("20000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);

            assertThatThrownBy(() -> inspectionService.record(lot.getId(), new RecordInspectionCommand(
                    InspectionType.INTAKE, null,
                    new BigDecimal("13.0"), SAFE_TEMPERATURE,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    new BigDecimal("60.0"), new BigDecimal("70.0"),
                    GrainGrade.A, "customer accepts the risk", null)))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("regulatory limit");
        }

        @Test
        @DisplayName("an inspection revises the expiry date to match measured condition")
        void inspectionRevisesExpiry() {
            GrainLot lot = receive(new BigDecimal("20000"), 0,
                    new BigDecimal("12.5"), new BigDecimal("17.0"));
            LocalDate optimisticExpiry = lot.getExpiryDate();

            // The lab finds it considerably wetter than the intake probe did.
            inspect(lot, "15.5", "1.0", "2.0", "0.5", "0.5", "3.0");

            assertThat(lot.getExpiryDate()).isBefore(optimisticExpiry);
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("FIFO and FEFO")
    class Picking {

        @Test
        @DisplayName("FEFO ships the lot closest to spoiling, even when it arrived last")
        void fefoPrefersEarliestExpiry() {
            GrainLot old = availableLot(new BigDecimal("30000"), 120,
                    new BigDecimal("12.5"), new BigDecimal("17.0"));
            GrainLot fresh = availableLot(new BigDecimal("30000"), 0,
                    new BigDecimal("15.5"), new BigDecimal("28.0"));

            assertThat(fresh.getExpiryDate()).isBefore(old.getExpiryDate());

            var preview = dispatchService.previewPickList(new DispatchService.PreviewRequest(
                    maizeId, warehouseId, new BigDecimal("40000"),
                    PickingStrategy.FEFO, GrainGrade.C, false));

            assertThat(preview.lines()).isNotEmpty();
            assertThat(preview.lines().get(0).lot().getId()).isEqualTo(fresh.getId());
        }

        @Test
        @DisplayName("FIFO ships the oldest intake first")
        void fifoPrefersOldestIntake() {
            GrainLot old = availableLot(new BigDecimal("30000"), 120,
                    new BigDecimal("12.5"), new BigDecimal("17.0"));
            availableLot(new BigDecimal("30000"), 0,
                    new BigDecimal("15.5"), new BigDecimal("28.0"));

            var preview = dispatchService.previewPickList(new DispatchService.PreviewRequest(
                    maizeId, warehouseId, new BigDecimal("40000"),
                    PickingStrategy.FIFO, GrainGrade.C, false));

            assertThat(preview.lines().get(0).lot().getId()).isEqualTo(old.getId());
        }

        @Test
        @DisplayName("a minimum grade filters out lower-graded lots")
        void minimumGradeIsRespected() {
            GrainLot premium = availableLot(new BigDecimal("10000"), 100,
                    new BigDecimal("12.5"), new BigDecimal("17.0"));
            GrainLot feed = receive(new BigDecimal("40000"), 0,
                    new BigDecimal("14.0"), new BigDecimal("22.0"));
            inspect(feed, "14.0", "3.5", "6.0", "2.5", "1.8", "8.0");

            assertThat(premium.getGrade()).isEqualTo(GrainGrade.A);
            assertThat(feed.getGrade()).isEqualTo(GrainGrade.C);

            var preview = dispatchService.previewPickList(new DispatchService.PreviewRequest(
                    maizeId, warehouseId, new BigDecimal("50000"),
                    PickingStrategy.FEFO, GrainGrade.B, false));

            assertThat(preview.lines())
                    .allSatisfy(line -> assertThat(line.lot().getGrade())
                            .isIn(GrainGrade.A, GrainGrade.B));
        }

        @Test
        @DisplayName("quarantined stock is never offered to the planner")
        void quarantinedStockIsInvisible() {
            receive(new BigDecimal("80000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);

            var preview = dispatchService.previewPickList(new DispatchService.PreviewRequest(
                    maizeId, warehouseId, new BigDecimal("10000"),
                    PickingStrategy.FEFO, null, false));

            assertThat(preview.lines()).isEmpty();
            assertThat(preview.shortfallKg()).isEqualByComparingTo("10000");
        }

        @Test
        @DisplayName("a preview reports a shortfall rather than pretending stock exists")
        void shortfallIsReported() {
            availableLot(new BigDecimal("5000"), 10, SAFE_MOISTURE, SAFE_TEMPERATURE);

            var preview = dispatchService.previewPickList(new DispatchService.PreviewRequest(
                    maizeId, warehouseId, new BigDecimal("50000"),
                    PickingStrategy.FEFO, GrainGrade.C, false));

            assertThat(preview.coverableQuantityKg()).isEqualByComparingTo("5000");
            assertThat(preview.shortfallKg()).isEqualByComparingTo("45000");
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("allocation and dispatch")
    class Fulfilment {

        @Test
        @DisplayName("allocation reserves stock without moving it")
        void allocationOnlyReserves() {
            GrainLot lot = availableLot(new BigDecimal("40000"), 30,
                    SAFE_MOISTURE, SAFE_TEMPERATURE);
            BigDecimal occupancyBefore = lot.getStorageBin().getOccupiedKg();

            DispatchOrder order = newOrder(new BigDecimal("25000"), PickingStrategy.FEFO);
            AllocationOutcome outcome = dispatchService.allocate(order.getId());

            assertThat(outcome.allocatedKg()).isEqualByComparingTo("25000");
            assertThat(outcome.shortfallKg()).isEqualByComparingTo("0");
            assertThat(order.getStatus()).isEqualTo(DispatchStatus.ALLOCATED);

            // Reserved, but still physically present.
            assertThat(lot.getQuantityKg()).isEqualByComparingTo("40000");
            assertThat(lot.getReservedQuantityKg()).isEqualByComparingTo("25000");
            assertThat(lot.availableQuantityKg()).isEqualByComparingTo("15000");
            assertThat(lot.getStorageBin().getOccupiedKg()).isEqualByComparingTo(occupancyBefore);
        }

        @Test
        @DisplayName("a second order cannot allocate stock the first one already reserved")
        void reservationsAreNotDoubleCounted() {
            availableLot(new BigDecimal("30000"), 30, SAFE_MOISTURE, SAFE_TEMPERATURE);

            DispatchOrder first = newOrder(new BigDecimal("25000"), PickingStrategy.FEFO);
            dispatchService.allocate(first.getId());

            DispatchOrder second = newOrder(new BigDecimal("25000"), PickingStrategy.FEFO);
            AllocationOutcome outcome = dispatchService.allocate(second.getId());

            // Only the 5000 kg the first order left behind is available.
            assertThat(outcome.allocatedKg()).isEqualByComparingTo("5000");
            assertThat(outcome.shortfallKg()).isEqualByComparingTo("20000");
            assertThat(second.getStatus()).isEqualTo(DispatchStatus.PARTIALLY_ALLOCATED);
        }

        @Test
        @DisplayName("dispatch reduces stock, clears the reservation, and writes the ledger")
        void dispatchShipsStock() {
            GrainLot lot = availableLot(new BigDecimal("40000"), 30,
                    SAFE_MOISTURE, SAFE_TEMPERATURE);
            BigDecimal occupancyBefore = lot.getStorageBin().getOccupiedKg();

            DispatchOrder order = newOrder(new BigDecimal("25000"), PickingStrategy.FEFO);
            dispatchService.allocate(order.getId());
            dispatchService.dispatch(order.getId(), new DispatchCommand(null, null));

            assertThat(order.getStatus()).isEqualTo(DispatchStatus.DISPATCHED);
            assertThat(lot.getQuantityKg()).isEqualByComparingTo("15000");
            assertThat(lot.getReservedQuantityKg()).isEqualByComparingTo("0");
            assertThat(lot.getStorageBin().getOccupiedKg())
                    .isEqualByComparingTo(occupancyBefore.subtract(new BigDecimal("25000")));

            StockMovement latest = movements(lot).get(0);
            assertThat(latest.getMovementType()).isEqualTo(MovementType.DISPATCH);
            assertThat(latest.getQuantityKg()).isEqualByComparingTo("-25000");
            assertThat(latest.getBalanceAfterKg()).isEqualByComparingTo("15000");
            assertThat(latest.getReferenceType()).isEqualTo("DISPATCH_ORDER");
        }

        @Test
        @DisplayName("a lot dispatched to zero closes itself")
        void emptyLotIsDepleted() {
            GrainLot lot = availableLot(new BigDecimal("10000"), 30,
                    SAFE_MOISTURE, SAFE_TEMPERATURE);

            DispatchOrder order = newOrder(new BigDecimal("10000"), PickingStrategy.FEFO);
            dispatchService.allocate(order.getId());
            dispatchService.dispatch(order.getId(), new DispatchCommand(null, null));

            assertThat(lot.getQuantityKg()).isEqualByComparingTo("0");
            assertThat(lot.getStatus()).isEqualTo(LotStatus.DEPLETED);
        }

        @Test
        @DisplayName("releasing an allocation hands the reservation back to the lot")
        void releaseReturnsStock() {
            GrainLot lot = availableLot(new BigDecimal("40000"), 30,
                    SAFE_MOISTURE, SAFE_TEMPERATURE);

            DispatchOrder order = newOrder(new BigDecimal("25000"), PickingStrategy.FEFO);
            dispatchService.allocate(order.getId());
            assertThat(lot.getReservedQuantityKg()).isEqualByComparingTo("25000");

            dispatchService.releaseAllocations(order.getId(), "customer deferred");

            assertThat(lot.getReservedQuantityKg()).isEqualByComparingTo("0");
            assertThat(lot.availableQuantityKg()).isEqualByComparingTo("40000");
            assertThat(order.getStatus()).isEqualTo(DispatchStatus.DRAFT);
            assertThat(order.getAllocations())
                    .allSatisfy(allocation -> assertThat(allocation.getStatus())
                            .isEqualTo(AllocationStatus.RELEASED));
        }

        @Test
        @DisplayName("an order that has already shipped cannot be cancelled")
        void shippedOrderCannotBeCancelled() {
            availableLot(new BigDecimal("40000"), 30, SAFE_MOISTURE, SAFE_TEMPERATURE);

            DispatchOrder order = newOrder(new BigDecimal("10000"), PickingStrategy.FEFO);
            dispatchService.allocate(order.getId());
            dispatchService.dispatch(order.getId(), new DispatchCommand(null, null));

            assertThatThrownBy(() -> dispatchService.cancel(order.getId(), "changed our minds"))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("already shipped");
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("corrections and movement")
    class Corrections {

        @Test
        @DisplayName("a transfer moves the whole lot and both bins' occupancy follows")
        void transferMovesOccupancy() {
            GrainLot lot = receive(new BigDecimal("30000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);
            BigDecimal sourceBefore = siloA1.getOccupiedKg();
            BigDecimal targetBefore = siloA2.getOccupiedKg();

            lotService.transfer(lot.getId(), new TransferCommand(siloA2.getId(), "rebalancing"));

            assertThat(lot.getStorageBin().getId()).isEqualTo(siloA2.getId());
            assertThat(lot.getQuantityKg()).isEqualByComparingTo("30000");
            assertThat(siloA1.getOccupiedKg())
                    .isEqualByComparingTo(sourceBefore.subtract(new BigDecimal("30000")));
            assertThat(siloA2.getOccupiedKg())
                    .isEqualByComparingTo(targetBefore.add(new BigDecimal("30000")));
        }

        @Test
        @DisplayName("a split produces a child lot that inherits provenance and condition")
        void splitCreatesTraceableChild() {
            GrainLot parent = availableLot(new BigDecimal("30000"), 20,
                    SAFE_MOISTURE, SAFE_TEMPERATURE);

            GrainLot child = lotService.split(parent.getId(),
                    new SplitCommand(new BigDecimal("12000"), siloA2.getId(), "part load"));

            assertThat(parent.getQuantityKg()).isEqualByComparingTo("18000");
            assertThat(child.getQuantityKg()).isEqualByComparingTo("12000");
            assertThat(child.getLotCode()).startsWith(parent.getLotCode() + "-S");
            assertThat(child.getIntakeDate()).isEqualTo(parent.getIntakeDate());
            assertThat(child.getGrade()).isEqualTo(parent.getGrade());
            assertThat(child.getStorageBin().getId()).isEqualTo(siloA2.getId());

            assertThat(movements(parent).get(0).getMovementType()).isEqualTo(MovementType.SPLIT_OUT);
            assertThat(movements(child).get(0).getMovementType()).isEqualTo(MovementType.SPLIT_IN);
        }

        @Test
        @DisplayName("a shortfall at stock count is recorded as shrinkage")
        void shortfallIsShrinkage() {
            GrainLot lot = receive(new BigDecimal("30000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);

            lotService.adjust(lot.getId(), new AdjustmentCommand(
                    new BigDecimal("29500"), "weighbridge recount after drying"));

            assertThat(lot.getQuantityKg()).isEqualByComparingTo("29500");
            assertThat(movements(lot).get(0).getMovementType()).isEqualTo(MovementType.SHRINKAGE);
            assertThat(lot.shrinkagePct()).isEqualByComparingTo("1.67");
        }

        @Test
        @DisplayName("an adjustment below the reserved quantity is refused")
        void cannotAdjustBelowReservations() {
            availableLot(new BigDecimal("30000"), 20, SAFE_MOISTURE, SAFE_TEMPERATURE);
            DispatchOrder order = newOrder(new BigDecimal("25000"), PickingStrategy.FEFO);
            dispatchService.allocate(order.getId());

            GrainLot lot = lotRepository.findAll().stream()
                    .filter(candidate -> candidate.getReservedQuantityKg().signum() > 0)
                    .findFirst().orElseThrow();

            assertThatThrownBy(() -> lotService.adjust(lot.getId(),
                    new AdjustmentCommand(new BigDecimal("1000"), "count says otherwise")))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("already reserved");
        }

        @Test
        @DisplayName("disposing of the whole lot closes it")
        void fullDisposalClosesLot() {
            GrainLot lot = receive(new BigDecimal("5000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);

            lotService.dispose(lot.getId(), new DisposalCommand(
                    new BigDecimal("5000"), "insect infestation beyond treatment"));

            assertThat(lot.getQuantityKg()).isEqualByComparingTo("0");
            assertThat(lot.getStatus()).isEqualTo(LotStatus.DISPOSED);
            assertThat(movements(lot).get(0).getMovementType()).isEqualTo(MovementType.DISPOSAL);
        }
    }

    // -----------------------------------------------------------------

    @Nested
    @DisplayName("condition monitoring")
    class Monitoring {

        @Test
        @DisplayName("a new reading updates the lot and re-scores its risk")
        void readingUpdatesRisk() {
            GrainLot lot = receive(new BigDecimal("20000"), 0,
                    new BigDecimal("12.5"), new BigDecimal("17.0"));
            Integer scoreBefore = lot.getSpoilageRiskScore();

            readingService.record(lot.getId(), new RecordReadingCommand(
                    new BigDecimal("16.5"), new BigDecimal("29.0"),
                    null, null, null, null, null));

            assertThat(lot.getCurrentMoisturePct()).isEqualByComparingTo("16.5");
            assertThat(lot.getCurrentTemperatureC()).isEqualByComparingTo("29.0");
            assertThat(lot.getSpoilageRiskScore()).isGreaterThan(scoreBefore);
        }

        @Test
        @DisplayName("a back-dated reading is kept as history but does not overwrite current condition")
        void backDatedReadingDoesNotOverwrite() {
            GrainLot lot = receive(new BigDecimal("20000"), 0,
                    new BigDecimal("13.0"), new BigDecimal("18.0"));

            readingService.record(lot.getId(), new RecordReadingCommand(
                    new BigDecimal("15.0"), new BigDecimal("26.0"), null, null,
                    java.time.Instant.now().minus(30, java.time.temporal.ChronoUnit.DAYS),
                    null, null));

            assertThat(lot.getCurrentMoisturePct()).isEqualByComparingTo("13.0");
            assertThat(readingService.history(lot.getId(), PageRequest.of(0, 10))
                    .getTotalElements()).isGreaterThanOrEqualTo(2);
        }

        @Test
        @DisplayName("a reading with no measurements at all is refused")
        void emptyReadingIsRefused() {
            GrainLot lot = receive(new BigDecimal("20000"), 0, SAFE_MOISTURE, SAFE_TEMPERATURE);

            assertThatThrownBy(() -> readingService.record(lot.getId(),
                    new RecordReadingCommand(null, null, null, null, null, null, null)))
                    .isInstanceOf(BusinessRuleException.class)
                    .hasMessageContaining("at least one measurement");
        }
    }

    // -----------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------

    private GrainLot receive(BigDecimal quantityKg, int daysAgo,
                             BigDecimal moisture, BigDecimal temperature) {
        return lotService.intake(new IntakeCommand(
                maizeId, warehouseId, siloA1.getId(), null,
                quantityKg, null, LocalDate.now().minusDays(daysAgo),
                moisture, temperature, null));
    }

    /** Receives a lot and inspects it clean, so it is graded and pickable. */
    private GrainLot availableLot(BigDecimal quantityKg, int daysAgo,
                                  BigDecimal moisture, BigDecimal temperature) {
        GrainLot lot = receive(quantityKg, daysAgo, moisture, temperature);
        inspect(lot, moisture.toPlainString(), "0.4", "1.2", "0.1", "0.1", "2.0");
        return lot;
    }

    private InspectionOutcome inspect(GrainLot lot, String moisture, String foreignMatter,
                                      String broken, String insect, String mould, String aflatoxin) {
        return inspectionService.record(lot.getId(), new RecordInspectionCommand(
                InspectionType.INTAKE, null,
                new BigDecimal(moisture), SAFE_TEMPERATURE,
                new BigDecimal(foreignMatter), new BigDecimal(broken),
                new BigDecimal(insect), new BigDecimal(mould),
                new BigDecimal(aflatoxin), new BigDecimal("71.0"),
                null, null, "integration test"));
    }

    private DispatchOrder newOrder(BigDecimal quantityKg, PickingStrategy strategy) {
        return dispatchService.createOrder(new CreateOrderCommand(
                maizeId, warehouseId, "Test Customer", quantityKg,
                strategy, GrainGrade.C, LocalDate.now().plusDays(7)));
    }

    /** Ledger for a lot, newest first. */
    private List<StockMovement> movements(GrainLot lot) {
        return movementRepository
                .findByGrainLotIdOrderByOccurredAtDescIdDesc(lot.getId(), PageRequest.of(0, 20))
                .getContent();
    }
}
