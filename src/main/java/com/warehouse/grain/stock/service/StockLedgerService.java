package com.warehouse.grain.stock.service;

import com.warehouse.grain.catalog.domain.StorageBin;
import com.warehouse.grain.common.CurrentUser;
import com.warehouse.grain.common.exception.BusinessRuleException;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.stock.domain.MovementType;
import com.warehouse.grain.stock.domain.StockMovement;
import com.warehouse.grain.stock.repository.StockMovementRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * The only place a lot's quantity changes.
 *
 * <p>Every change is applied to the lot, reflected in the holding bin's
 * occupancy, and written to the ledger in one transaction, so the three can
 * never disagree. Callers hand in a signed delta; the ledger row records the
 * resulting balance so historical positions can be read back directly.
 *
 * <p>A lot occupies exactly one bin. Moving part of a lot elsewhere means
 * splitting it first, which is why {@link MovementType#TRANSFER} always carries
 * the whole lot and leaves the quantity untouched.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StockLedgerService {

    private final StockMovementRepository movementRepository;

    /**
     * Applies a quantity change and records it.
     *
     * @param command what changed and why
     * @return the ledger entry that was written
     */
    @Transactional
    public StockMovement record(MovementCommand command) {
        GrainLot lot = command.lot();
        MovementType type = command.movementType();
        BigDecimal delta = command.signedQuantityKg();

        validate(command);

        if (type == MovementType.TRANSFER) {
            moveWholeLotBetweenBins(command);
        } else {
            applyOccupancy(command, delta);
            lot.applyQuantityChange(delta);
        }

        StockMovement movement = new StockMovement();
        movement.setGrainLot(lot);
        movement.setMovementType(type);
        movement.setQuantityKg(delta);
        movement.setBalanceAfterKg(lot.getQuantityKg());
        movement.setFromBin(command.fromBin());
        movement.setToBin(command.toBin());
        movement.setReferenceType(command.referenceType());
        movement.setReferenceId(command.referenceId());
        movement.setReason(command.reason());
        movement.setOccurredAt(command.occurredAt() != null ? command.occurredAt() : Instant.now());
        movement.setPerformedBy(CurrentUser.username());

        StockMovement saved = movementRepository.save(movement);
        log.debug("Recorded {} of {} kg on lot {} (balance {} kg)",
                type, delta.toPlainString(), lot.getLotCode(), lot.getQuantityKg().toPlainString());
        return saved;
    }

    private void validate(MovementCommand command) {
        MovementType type = command.movementType();
        BigDecimal delta = command.signedQuantityKg();

        if (type == MovementType.TRANSFER) {
            if (delta.signum() != 0) {
                throw new BusinessRuleException(
                        "A transfer moves a whole lot between bins and cannot change its quantity");
            }
            if (command.toBin() == null) {
                throw new BusinessRuleException("A transfer needs a destination bin");
            }
            return;
        }

        if (delta.signum() == 0) {
            throw new BusinessRuleException(type + " must change the quantity by a non-zero amount");
        }
        if (delta.signum() > 0 && !type.canIncrease()) {
            throw new BusinessRuleException(type + " can only reduce stock");
        }
        if (delta.signum() < 0 && type == MovementType.INTAKE) {
            throw new BusinessRuleException("An intake cannot reduce stock");
        }
    }

    private void moveWholeLotBetweenBins(MovementCommand command) {
        GrainLot lot = command.lot();
        BigDecimal quantity = lot.getQuantityKg();
        StorageBin destination = command.toBin();

        if (!destination.canAccept(quantity)) {
            throw new BusinessRuleException("Bin " + destination.getCode() + " cannot accept "
                    + quantity.toPlainString() + " kg (free capacity "
                    + destination.availableCapacityKg().toPlainString() + " kg, status "
                    + destination.getStatus() + ")");
        }

        if (command.fromBin() != null) {
            command.fromBin().removeOccupancy(quantity);
        }
        destination.addOccupancy(quantity);
        lot.setStorageBin(destination);
    }

    private void applyOccupancy(MovementCommand command, BigDecimal delta) {
        if (delta.signum() > 0) {
            StorageBin destination = command.toBin();
            if (destination != null) {
                if (!destination.canAccept(delta)) {
                    throw new BusinessRuleException("Bin " + destination.getCode() + " cannot accept "
                            + delta.toPlainString() + " kg (free capacity "
                            + destination.availableCapacityKg().toPlainString() + " kg, status "
                            + destination.getStatus() + ")");
                }
                destination.addOccupancy(delta);
            }
        } else {
            StorageBin source = command.fromBin();
            if (source != null) {
                source.removeOccupancy(delta.abs());
            }
        }
    }

    /**
     * Balance of a lot as it stood at a past instant, read from the ledger
     * rather than recomputed.
     *
     * @return the balance, or null if the lot had no movements by then
     */
    @Transactional(readOnly = true)
    public BigDecimal balanceAsOf(Long lotId, Instant asOf) {
        List<BigDecimal> balances = movementRepository.findBalanceAsOf(lotId, asOf, PageRequest.of(0, 1));
        return balances.isEmpty() ? null : balances.get(0);
    }

    /**
     * A quantity change to apply to one lot.
     *
     * @param signedQuantityKg positive adds stock, negative removes it, zero
     *                         only for a whole-lot transfer
     * @param fromBin          bin losing grain, required when stock leaves
     * @param toBin            bin gaining grain, required when stock arrives
     * @param referenceType    originating document type, e.g. DISPATCH_ORDER
     */
    public record MovementCommand(
            GrainLot lot,
            MovementType movementType,
            BigDecimal signedQuantityKg,
            StorageBin fromBin,
            StorageBin toBin,
            String referenceType,
            Long referenceId,
            String reason,
            Instant occurredAt) {

        public static MovementCommand of(GrainLot lot, MovementType type, BigDecimal signedQuantityKg,
                                         String reason) {
            StorageBin bin = lot.getStorageBin();
            boolean inbound = signedQuantityKg.signum() > 0;
            return new MovementCommand(lot, type, signedQuantityKg,
                    inbound ? null : bin, inbound ? bin : null,
                    null, null, reason, Instant.now());
        }
    }
}
