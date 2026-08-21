package com.warehouse.grain.lot.service;

import com.warehouse.grain.catalog.domain.BinStatus;
import com.warehouse.grain.catalog.domain.GrainType;
import com.warehouse.grain.catalog.domain.StorageBin;
import com.warehouse.grain.catalog.domain.Supplier;
import com.warehouse.grain.catalog.domain.Warehouse;
import com.warehouse.grain.catalog.repository.GrainTypeRepository;
import com.warehouse.grain.catalog.repository.StorageBinRepository;
import com.warehouse.grain.catalog.repository.SupplierRepository;
import com.warehouse.grain.catalog.repository.WarehouseRepository;
import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.common.exception.ResourceNotFoundException;
import com.warehouse.grain.condition.service.ConditionReadingService;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.domain.LotStatus;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import com.warehouse.grain.lot.repository.StockSummaryRow;
import com.warehouse.grain.lot.service.LotCommands.AdjustmentCommand;
import com.warehouse.grain.lot.service.LotCommands.DisposalCommand;
import com.warehouse.grain.lot.service.LotCommands.IntakeCommand;
import com.warehouse.grain.lot.service.LotCommands.SplitCommand;
import com.warehouse.grain.lot.service.LotCommands.StatusChangeCommand;
import com.warehouse.grain.lot.service.LotCommands.TransferCommand;
import com.warehouse.grain.spoilage.domain.AssessmentTrigger;
import com.warehouse.grain.spoilage.service.SpoilageAssessmentService;
import com.warehouse.grain.spoilage.service.SpoilageRiskEngine;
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
import java.util.List;

/**
 * Lifecycle operations on grain lots.
 *
 * <p>Every quantity change is delegated to {@link StockLedgerService} so it
 * lands in the ledger, and every operation that could plausibly change a lot's
 * risk profile re-runs the spoilage assessment before returning.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LotService {

    private static final String REFERENCE_TYPE_LOT = "GRAIN_LOT";

    private final GrainLotRepository lotRepository;
    private final GrainTypeRepository grainTypeRepository;
    private final WarehouseRepository warehouseRepository;
    private final StorageBinRepository binRepository;
    private final SupplierRepository supplierRepository;
    private final StockLedgerService ledger;
    private final LotCodeGenerator codeGenerator;
    private final SpoilageAssessmentService assessmentService;
    private final SpoilageRiskEngine riskEngine;
    private final ConditionReadingService readingService;

    // -----------------------------------------------------------------
    // Intake
    // -----------------------------------------------------------------

    /**
     * Receives a delivery as a new lot.
     *
     * <p>The lot starts in quarantine: it is on the books and visible, but not
     * pickable until a quality inspection clears it. Nothing leaves the site
     * ungraded that way.
     */
    @Transactional
    public GrainLot intake(IntakeCommand command) {
        GrainType grainType = requireGrainType(command.grainTypeId());
        Warehouse warehouse = requireWarehouse(command.warehouseId());
        LocalDate intakeDate = command.intakeDate() != null ? command.intakeDate() : LocalDate.now();

        if (intakeDate.isAfter(LocalDate.now())) {
            throw new BusinessRuleException("intakeDate cannot be in the future");
        }
        if (command.harvestDate() != null && command.harvestDate().isAfter(intakeDate)) {
            throw new BusinessRuleException("harvestDate cannot be after intakeDate");
        }

        GrainLot lot = new GrainLot();
        lot.setLotCode(codeGenerator.next(grainType, intakeDate));
        lot.setGrainType(grainType);
        lot.setWarehouse(warehouse);
        lot.setSupplier(command.supplierId() != null ? requireSupplier(command.supplierId()) : null);
        lot.setReceivedQuantityKg(command.quantityKg());
        lot.setQuantityKg(BigDecimal.ZERO);
        lot.setReservedQuantityKg(BigDecimal.ZERO);
        lot.setHarvestDate(command.harvestDate());
        lot.setIntakeDate(intakeDate);
        lot.setStatus(LotStatus.IN_QUARANTINE);
        lot.setGrade(GrainGrade.UNGRADED);
        lot.setCurrentMoisturePct(command.moisturePct());
        lot.setCurrentTemperatureC(command.temperatureC());
        lot.setNotes(command.notes());
        lot.setExpiryDate(deriveExpiryDate(lot, intakeDate));

        StorageBin bin = null;
        if (command.storageBinId() != null) {
            bin = requireBinForIntake(command.storageBinId(), warehouse, command.quantityKg());
            lot.setStorageBin(bin);
        }

        lot = lotRepository.save(lot);

        ledger.record(new MovementCommand(lot, MovementType.INTAKE, command.quantityKg(),
                null, bin, REFERENCE_TYPE_LOT, lot.getId(),
                "Goods received into lot " + lot.getLotCode(), Instant.now()));

        if (command.moisturePct() != null || command.temperatureC() != null) {
            readingService.recordIntakeReading(lot, command.moisturePct(), command.temperatureC());
        }

        assessmentService.assess(lot, AssessmentTrigger.MOVEMENT);
        log.info("Received lot {} of {} kg {}", lot.getLotCode(),
                command.quantityKg().toPlainString(), grainType.getCode());
        return lot;
    }

    // -----------------------------------------------------------------
    // Movement between bins
    // -----------------------------------------------------------------

    @Transactional
    public GrainLot transfer(Long lotId, TransferCommand command) {
        GrainLot lot = requireLotForUpdate(lotId);
        assertOpen(lot);

        StorageBin destination = binRepository.findByIdForUpdate(command.toBinId())
                .orElseThrow(() -> ResourceNotFoundException.of("Storage bin", command.toBinId()));

        if (lot.getStorageBin() != null && lot.getStorageBin().getId().equals(destination.getId())) {
            throw new BusinessRuleException("Lot " + lot.getLotCode()
                    + " is already in bin " + destination.getCode());
        }
        if (!destination.getWarehouse().getId().equals(lot.getWarehouse().getId())) {
            throw new BusinessRuleException("Bin " + destination.getCode()
                    + " belongs to a different warehouse than lot " + lot.getLotCode());
        }

        StorageBin source = lot.getStorageBin();
        ledger.record(new MovementCommand(lot, MovementType.TRANSFER, BigDecimal.ZERO,
                source, destination, REFERENCE_TYPE_LOT, lot.getId(),
                command.reason(), Instant.now()));

        // A different bin can mean different aeration, which changes the score.
        assessmentService.assess(lot, AssessmentTrigger.MOVEMENT);
        return lot;
    }

    /**
     * Splits a quantity out of a lot into a new child lot.
     *
     * <p>A lot occupies exactly one bin, so this is how part of a delivery is
     * moved, dispatched, or quarantined separately. The child inherits the
     * parent's provenance, condition, and grade, and carries a derived code so
     * the relationship stays visible on paperwork.
     */
    @Transactional
    public GrainLot split(Long lotId, SplitCommand command) {
        GrainLot parent = requireLotForUpdate(lotId);
        assertOpen(parent);

        if (parent.availableQuantityKg().compareTo(command.quantityKg()) < 0) {
            throw new BusinessRuleException("Lot " + parent.getLotCode() + " has only "
                    + parent.availableQuantityKg().toPlainString()
                    + " kg unreserved; cannot split out " + command.quantityKg().toPlainString() + " kg");
        }
        if (parent.getQuantityKg().compareTo(command.quantityKg()) == 0) {
            throw new BusinessRuleException(
                    "Splitting the whole lot would leave the parent empty; transfer it instead");
        }

        StorageBin destination = command.toBinId() != null
                ? binRepository.findByIdForUpdate(command.toBinId())
                        .orElseThrow(() -> ResourceNotFoundException.of("Storage bin", command.toBinId()))
                : parent.getStorageBin();

        GrainLot child = new GrainLot();
        child.setLotCode(codeGenerator.nextSplit(parent.getLotCode()));
        child.setGrainType(parent.getGrainType());
        child.setWarehouse(destination != null ? destination.getWarehouse() : parent.getWarehouse());
        child.setStorageBin(destination);
        child.setSupplier(parent.getSupplier());
        child.setReceivedQuantityKg(command.quantityKg());
        child.setQuantityKg(BigDecimal.ZERO);
        child.setReservedQuantityKg(BigDecimal.ZERO);
        child.setHarvestDate(parent.getHarvestDate());
        child.setIntakeDate(parent.getIntakeDate());
        child.setExpiryDate(parent.getExpiryDate());
        child.setStatus(parent.getStatus());
        child.setGrade(parent.getGrade());
        child.setCurrentMoisturePct(parent.getCurrentMoisturePct());
        child.setCurrentTemperatureC(parent.getCurrentTemperatureC());
        child.setLastReadingAt(parent.getLastReadingAt());
        child.setNotes("Split from " + parent.getLotCode()
                + (command.reason() != null ? ": " + command.reason() : ""));
        child = lotRepository.save(child);

        Instant now = Instant.now();
        ledger.record(new MovementCommand(parent, MovementType.SPLIT_OUT,
                command.quantityKg().negate(), parent.getStorageBin(), null,
                REFERENCE_TYPE_LOT, child.getId(),
                "Split into " + child.getLotCode(), now));

        ledger.record(new MovementCommand(child, MovementType.SPLIT_IN,
                command.quantityKg(), null, destination,
                REFERENCE_TYPE_LOT, parent.getId(),
                "Split from " + parent.getLotCode(), now));

        assessmentService.assess(child, AssessmentTrigger.MOVEMENT);
        log.info("Split {} kg out of lot {} into {}",
                command.quantityKg().toPlainString(), parent.getLotCode(), child.getLotCode());
        return child;
    }

    // -----------------------------------------------------------------
    // Corrections and write-offs
    // -----------------------------------------------------------------

    /**
     * Reconciles a lot to a counted quantity.
     *
     * <p>A shortfall is recorded as shrinkage rather than a plain adjustment,
     * because losing weight in store is a distinct, expected phenomenon worth
     * reporting on separately from data-entry corrections.
     */
    @Transactional
    public GrainLot adjust(Long lotId, AdjustmentCommand command) {
        GrainLot lot = requireLotForUpdate(lotId);
        assertOpen(lot);

        BigDecimal delta = command.countedQuantityKg().subtract(lot.getQuantityKg());
        if (delta.signum() == 0) {
            throw new BusinessRuleException("Counted quantity already matches the recorded quantity");
        }
        if (command.countedQuantityKg().compareTo(lot.getReservedQuantityKg()) < 0) {
            throw new BusinessRuleException("Counted quantity is below the "
                    + lot.getReservedQuantityKg().toPlainString()
                    + " kg already reserved on this lot; release reservations first");
        }

        MovementType type = delta.signum() < 0 ? MovementType.SHRINKAGE : MovementType.ADJUSTMENT;
        ledger.record(new MovementCommand(lot, type, delta,
                delta.signum() < 0 ? lot.getStorageBin() : null,
                delta.signum() > 0 ? lot.getStorageBin() : null,
                REFERENCE_TYPE_LOT, lot.getId(), command.reason(), Instant.now()));

        assessmentService.assess(lot, AssessmentTrigger.MOVEMENT);
        return lot;
    }

    @Transactional
    public GrainLot dispose(Long lotId, DisposalCommand command) {
        GrainLot lot = requireLotForUpdate(lotId);
        assertOpen(lot);

        if (lot.availableQuantityKg().compareTo(command.quantityKg()) < 0) {
            throw new BusinessRuleException("Lot " + lot.getLotCode() + " has only "
                    + lot.availableQuantityKg().toPlainString()
                    + " kg unreserved; release reservations before disposing of "
                    + command.quantityKg().toPlainString() + " kg");
        }

        ledger.record(new MovementCommand(lot, MovementType.DISPOSAL, command.quantityKg().negate(),
                lot.getStorageBin(), null, REFERENCE_TYPE_LOT, lot.getId(),
                command.reason(), Instant.now()));

        if (lot.getQuantityKg().signum() == 0) {
            lot.setStatus(LotStatus.DISPOSED);
        }
        log.info("Disposed of {} kg from lot {}: {}",
                command.quantityKg().toPlainString(), lot.getLotCode(), command.reason());
        return lot;
    }

    // -----------------------------------------------------------------
    // Status
    // -----------------------------------------------------------------

    /** Clears a quarantined or held lot for picking. Requires a grade. */
    @Transactional
    public GrainLot release(Long lotId, StatusChangeCommand command) {
        GrainLot lot = requireLotForUpdate(lotId);

        if (lot.getStatus() == LotStatus.AVAILABLE) {
            throw new BusinessRuleException("Lot " + lot.getLotCode() + " is already available");
        }
        if (lot.getStatus().isClosed()) {
            throw new BusinessRuleException("Lot " + lot.getLotCode()
                    + " is " + lot.getStatus() + " and cannot be released");
        }
        if (lot.getGrade() == null || lot.getGrade() == GrainGrade.UNGRADED) {
            throw new BusinessRuleException("Lot " + lot.getLotCode()
                    + " must be inspected and graded before it can be released");
        }
        if (lot.getGrade() == GrainGrade.REJECT) {
            throw new BusinessRuleException("Lot " + lot.getLotCode()
                    + " is graded REJECT and cannot be released for dispatch");
        }

        lot.setStatus(LotStatus.AVAILABLE);
        appendNote(lot, "Released: " + command.reason());
        return lot;
    }

    /** Freezes a lot so it cannot be allocated, without changing its quantity. */
    @Transactional
    public GrainLot hold(Long lotId, StatusChangeCommand command) {
        GrainLot lot = requireLotForUpdate(lotId);

        if (lot.getStatus().isClosed()) {
            throw new BusinessRuleException("Lot " + lot.getLotCode()
                    + " is " + lot.getStatus() + " and cannot be put on hold");
        }
        lot.setStatus(LotStatus.ON_HOLD);
        appendNote(lot, "On hold: " + command.reason());
        log.info("Lot {} placed on hold: {}", lot.getLotCode(), command.reason());
        return lot;
    }

    // -----------------------------------------------------------------
    // Queries
    // -----------------------------------------------------------------

    /**
     * Loads a lot with the associations a response names.
     *
     * <p>Also used to re-read after a write operation: the transaction has
     * committed by the time the response is assembled, and open-session-in-view
     * is off, so nothing may be left to lazy loading.
     */
    @Transactional(readOnly = true)
    public GrainLot requireLot(Long lotId) {
        return lotRepository.findWithDetailsById(lotId)
                .orElseThrow(() -> ResourceNotFoundException.of("Grain lot", lotId));
    }

    @Transactional(readOnly = true)
    public GrainLot requireLotByCode(String lotCode) {
        return lotRepository.findWithDetailsByLotCode(lotCode)
                .orElseThrow(() -> ResourceNotFoundException.of("Grain lot", lotCode));
    }

    @Transactional(readOnly = true)
    public Page<GrainLot> search(LotSearchCriteria criteria, Pageable pageable) {
        return lotRepository.findAll(LotSpecifications.matching(criteria), pageable);
    }

    @Transactional(readOnly = true)
    public List<StockSummaryRow> stockByGrainType(Long warehouseId) {
        return lotRepository.summariseStockByGrainType(warehouseId);
    }

    @Transactional(readOnly = true)
    public List<GrainLot> expiringWithin(int days) {
        LocalDate today = LocalDate.now();
        return lotRepository.findExpiringBetween(today, today.plusDays(days));
    }

    /**
     * Recomputes a lot's expiry from its current condition.
     *
     * <p>Called after an inspection, so that a lot found wetter than expected
     * moves up the FEFO queue instead of keeping the optimistic date it was
     * given at intake.
     */
    @Transactional
    public void refreshExpiryDate(GrainLot lot) {
        LocalDate revised = deriveExpiryDate(lot, lot.getIntakeDate());
        if (!revised.equals(lot.getExpiryDate())) {
            log.info("Lot {} expiry revised from {} to {}",
                    lot.getLotCode(), lot.getExpiryDate(), revised);
            lot.setExpiryDate(revised);
        }
    }

    // -----------------------------------------------------------------
    // Internals
    // -----------------------------------------------------------------

    /**
     * Expiry from the allowable storage time at the lot's known condition,
     * falling back to the commodity's flat shelf life when nothing has been
     * measured yet.
     */
    private LocalDate deriveExpiryDate(GrainLot lot, LocalDate from) {
        GrainType grainType = lot.getGrainType();
        if (lot.getCurrentMoisturePct() == null && lot.getCurrentTemperatureC() == null) {
            return from.plusDays(grainType.getDefaultShelfLifeDays());
        }

        SpoilageRiskEngine.RiskInput input = new SpoilageRiskEngine.RiskInput(
                lot.getLotCode(),
                lot.getCurrentMoisturePct(),
                lot.getCurrentTemperatureC(),
                lot.getLastReadingAt(),
                grainType.getSafeMoisturePct(),
                grainType.getCriticalMoisturePct(),
                grainType.getSafeTemperatureC(),
                grainType.getCriticalTemperatureC(),
                grainType.getDefaultShelfLifeDays(),
                from, null, lot.getGrade(), false,
                null, null, null, grainType.getMaxAflatoxinPpb(),
                List.of(), null, false);

        return from.plusDays(riskEngine.allowableStorageDays(input));
    }

    private GrainLot requireLotForUpdate(Long lotId) {
        return lotRepository.findByIdForUpdate(lotId)
                .orElseThrow(() -> ResourceNotFoundException.of("Grain lot", lotId));
    }

    private void assertOpen(GrainLot lot) {
        if (lot.getStatus().isClosed()) {
            throw new BusinessRuleException("Lot " + lot.getLotCode() + " is "
                    + lot.getStatus() + " and can no longer be changed");
        }
    }

    private StorageBin requireBinForIntake(Long binId, Warehouse warehouse, BigDecimal quantityKg) {
        StorageBin bin = binRepository.findByIdForUpdate(binId)
                .orElseThrow(() -> ResourceNotFoundException.of("Storage bin", binId));

        if (!bin.getWarehouse().getId().equals(warehouse.getId())) {
            throw new BusinessRuleException("Bin " + bin.getCode()
                    + " does not belong to warehouse " + warehouse.getCode());
        }
        if (bin.getStatus() != BinStatus.AVAILABLE && bin.getStatus() != BinStatus.QUARANTINE) {
            throw new BusinessRuleException("Bin " + bin.getCode() + " is " + bin.getStatus()
                    + " and cannot receive grain");
        }
        if (bin.availableCapacityKg().compareTo(quantityKg) < 0) {
            throw new BusinessRuleException("Bin " + bin.getCode() + " has only "
                    + bin.availableCapacityKg().toPlainString() + " kg of free capacity");
        }
        return bin;
    }

    private void appendNote(GrainLot lot, String note) {
        String existing = lot.getNotes();
        String combined = existing == null || existing.isBlank() ? note : existing + "\n" + note;
        lot.setNotes(combined.length() > 1000 ? combined.substring(combined.length() - 1000) : combined);
    }

    private GrainType requireGrainType(Long id) {
        return grainTypeRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Grain type", id));
    }

    private Warehouse requireWarehouse(Long id) {
        return warehouseRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Warehouse", id));
    }

    private Supplier requireSupplier(Long id) {
        return supplierRepository.findById(id)
                .orElseThrow(() -> ResourceNotFoundException.of("Supplier", id));
    }
}
