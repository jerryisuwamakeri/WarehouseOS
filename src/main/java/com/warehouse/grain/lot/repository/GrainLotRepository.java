package com.warehouse.grain.lot.repository;

import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.domain.LotStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface GrainLotRepository extends JpaRepository<GrainLot, Long>, JpaSpecificationExecutor<GrainLot> {

    Optional<GrainLot> findByLotCode(String lotCode);

    /**
     * Loads a lot with every association a detail response names.
     *
     * <p>Open-session-in-view is off, so responses are assembled after the
     * transaction closes. Anything the DTO touches has to be fetched here.
     */
    @EntityGraph(attributePaths = {"grainType", "warehouse", "storageBin", "supplier"})
    Optional<GrainLot> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"grainType", "warehouse", "storageBin", "supplier"})
    Optional<GrainLot> findWithDetailsByLotCode(String lotCode);

    boolean existsByLotCode(String lotCode);

    /**
     * Locks a single lot for update. Used by every operation that changes
     * quantity, so that concurrent dispatches cannot both read the same
     * balance and each subtract from it.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from GrainLot l where l.id = :id")
    Optional<GrainLot> findByIdForUpdate(@Param("id") Long id);

    // -----------------------------------------------------------------
    // Pick-list candidates
    //
    // Both queries filter on free quantity rather than total quantity, so a
    // lot already fully reserved by another order is never offered twice.
    // The PESSIMISTIC_WRITE lock holds the candidate rows for the duration of
    // the allocating transaction.
    // -----------------------------------------------------------------

    /** FIFO: oldest intake first, ties broken by lot id for a stable order. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select l from GrainLot l
            where l.grainType.id = :grainTypeId
              and l.status = com.warehouse.grain.lot.domain.LotStatus.AVAILABLE
              and l.quantityKg - l.reservedQuantityKg > 0
              and (:warehouseId is null or l.warehouse.id = :warehouseId)
              and (:#{#grades == null} = true or l.grade in :grades)
              and (:includeExpired = true or l.expiryDate >= :today)
            order by l.intakeDate asc, l.id asc
            """)
    List<GrainLot> findFifoCandidates(@Param("grainTypeId") Long grainTypeId,
                                      @Param("warehouseId") Long warehouseId,
                                      @Param("grades") Collection<GrainGrade> grades,
                                      @Param("includeExpired") boolean includeExpired,
                                      @Param("today") LocalDate today,
                                      Pageable pageable);

    /** FEFO: earliest expiry first, ties broken by intake date then lot id. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select l from GrainLot l
            where l.grainType.id = :grainTypeId
              and l.status = com.warehouse.grain.lot.domain.LotStatus.AVAILABLE
              and l.quantityKg - l.reservedQuantityKg > 0
              and (:warehouseId is null or l.warehouse.id = :warehouseId)
              and (:#{#grades == null} = true or l.grade in :grades)
              and (:includeExpired = true or l.expiryDate >= :today)
            order by l.expiryDate asc, l.intakeDate asc, l.id asc
            """)
    List<GrainLot> findFefoCandidates(@Param("grainTypeId") Long grainTypeId,
                                      @Param("warehouseId") Long warehouseId,
                                      @Param("grades") Collection<GrainGrade> grades,
                                      @Param("includeExpired") boolean includeExpired,
                                      @Param("today") LocalDate today,
                                      Pageable pageable);

    // -----------------------------------------------------------------
    // Pick-list preview
    //
    // Same ordering as the allocating queries but without the lock: a preview
    // reserves nothing, so holding rows would block real work for no reason.
    // These also run inside read-only transactions, where MySQL rejects
    // SELECT ... FOR UPDATE outright.
    // -----------------------------------------------------------------

    @Query("""
            select l from GrainLot l
            left join fetch l.storageBin
            where l.grainType.id = :grainTypeId
              and l.status = com.warehouse.grain.lot.domain.LotStatus.AVAILABLE
              and l.quantityKg - l.reservedQuantityKg > 0
              and (:warehouseId is null or l.warehouse.id = :warehouseId)
              and (:#{#grades == null} = true or l.grade in :grades)
              and (:includeExpired = true or l.expiryDate >= :today)
            order by l.intakeDate asc, l.id asc
            """)
    List<GrainLot> previewFifoCandidates(@Param("grainTypeId") Long grainTypeId,
                                         @Param("warehouseId") Long warehouseId,
                                         @Param("grades") Collection<GrainGrade> grades,
                                         @Param("includeExpired") boolean includeExpired,
                                         @Param("today") LocalDate today,
                                         Pageable pageable);

    @Query("""
            select l from GrainLot l
            left join fetch l.storageBin
            where l.grainType.id = :grainTypeId
              and l.status = com.warehouse.grain.lot.domain.LotStatus.AVAILABLE
              and l.quantityKg - l.reservedQuantityKg > 0
              and (:warehouseId is null or l.warehouse.id = :warehouseId)
              and (:#{#grades == null} = true or l.grade in :grades)
              and (:includeExpired = true or l.expiryDate >= :today)
            order by l.expiryDate asc, l.intakeDate asc, l.id asc
            """)
    List<GrainLot> previewFefoCandidates(@Param("grainTypeId") Long grainTypeId,
                                         @Param("warehouseId") Long warehouseId,
                                         @Param("grades") Collection<GrainGrade> grades,
                                         @Param("includeExpired") boolean includeExpired,
                                         @Param("today") LocalDate today,
                                         Pageable pageable);

    // -----------------------------------------------------------------
    // Monitoring and reporting
    // -----------------------------------------------------------------

    /** Open lots, oldest assessment first, for the periodic risk sweep. */
    @Query("""
            select l from GrainLot l
            where l.status in (com.warehouse.grain.lot.domain.LotStatus.AVAILABLE,
                               com.warehouse.grain.lot.domain.LotStatus.IN_QUARANTINE,
                               com.warehouse.grain.lot.domain.LotStatus.ON_HOLD)
              and l.quantityKg > 0
            order by case when l.lastAssessedAt is null then 0 else 1 end asc,
                     l.lastAssessedAt asc
            """)
    List<GrainLot> findLotsDueForAssessment(Pageable pageable);

    @Query("""
            select l from GrainLot l
            join fetch l.grainType
            join fetch l.warehouse
            left join fetch l.storageBin
            left join fetch l.supplier
            where l.status = com.warehouse.grain.lot.domain.LotStatus.AVAILABLE
              and l.quantityKg > 0
              and l.expiryDate between :from and :to
            order by l.expiryDate asc
            """)
    List<GrainLot> findExpiringBetween(@Param("from") LocalDate from, @Param("to") LocalDate to);

    List<GrainLot> findAllByStorageBinIdAndStatusNotIn(Long binId, Collection<LotStatus> excluded);

    /** Per-commodity stock totals across open lots. */
    @Query("""
            select new com.warehouse.grain.lot.repository.StockSummaryRow(
                gt.id, gt.code, gt.name,
                count(l),
                coalesce(sum(l.quantityKg), 0),
                coalesce(sum(l.reservedQuantityKg), 0))
            from GrainLot l
            join l.grainType gt
            where l.quantityKg > 0
              and l.status not in (com.warehouse.grain.lot.domain.LotStatus.DISPOSED,
                                   com.warehouse.grain.lot.domain.LotStatus.DEPLETED)
              and (:warehouseId is null or l.warehouse.id = :warehouseId)
            group by gt.id, gt.code, gt.name
            order by gt.name asc
            """)
    List<StockSummaryRow> summariseStockByGrainType(@Param("warehouseId") Long warehouseId);

    /** Lot counts per risk band, for the dashboard. */
    @Query("""
            select l.spoilageRiskLevel, count(l), coalesce(sum(l.quantityKg), 0)
            from GrainLot l
            where l.quantityKg > 0
              and l.status not in (com.warehouse.grain.lot.domain.LotStatus.DISPOSED,
                                   com.warehouse.grain.lot.domain.LotStatus.DEPLETED)
              and (:warehouseId is null or l.warehouse.id = :warehouseId)
            group by l.spoilageRiskLevel
            """)
    List<Object[]> countByRiskLevel(@Param("warehouseId") Long warehouseId);

    Page<GrainLot> findAllByStatus(LotStatus status, Pageable pageable);
}
