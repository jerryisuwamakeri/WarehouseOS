package com.warehouse.grain.stock.repository;

import com.warehouse.grain.stock.domain.MovementType;
import com.warehouse.grain.stock.domain.StockMovement;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    // Ledger responses name the lot and both bins, and are mapped after the
    // transaction closes, so the whole graph is fetched in one query.
    @EntityGraph(attributePaths = {"grainLot", "fromBin", "toBin"})
    Page<StockMovement> findByGrainLotIdOrderByOccurredAtDescIdDesc(Long lotId, Pageable pageable);

    @EntityGraph(attributePaths = {"grainLot", "fromBin", "toBin"})
    Page<StockMovement> findAllBy(Pageable pageable);

    @EntityGraph(attributePaths = {"grainLot", "fromBin", "toBin"})
    Page<StockMovement> findByMovementTypeOrderByOccurredAtDesc(MovementType type, Pageable pageable);

    @EntityGraph(attributePaths = {"grainLot", "fromBin", "toBin"})
    Page<StockMovement> findByOccurredAtBetweenOrderByOccurredAtDesc(
            Instant from, Instant to, Pageable pageable);

    /**
     * Balance of a lot as at a past instant, reconstructed from the ledger.
     * Returns null when the lot had no movements by then.
     */
    @Query("""
            select m.balanceAfterKg from StockMovement m
            where m.grainLot.id = :lotId and m.occurredAt <= :asOf
            order by m.occurredAt desc, m.id desc
            """)
    List<BigDecimal> findBalanceAsOf(@Param("lotId") Long lotId,
                                     @Param("asOf") Instant asOf,
                                     Pageable pageable);

    /** Total moved per type over a window, for throughput reporting. */
    @Query("""
            select m.movementType, coalesce(sum(abs(m.quantityKg)), 0), count(m)
            from StockMovement m
            where m.occurredAt between :from and :to
            group by m.movementType
            """)
    List<Object[]> summariseByTypeBetween(@Param("from") Instant from, @Param("to") Instant to);
}
