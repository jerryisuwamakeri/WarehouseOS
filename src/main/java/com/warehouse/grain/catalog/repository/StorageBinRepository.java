package com.warehouse.grain.catalog.repository;

import com.warehouse.grain.catalog.domain.BinStatus;
import com.warehouse.grain.catalog.domain.StorageBin;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StorageBinRepository extends JpaRepository<StorageBin, Long> {

    Optional<StorageBin> findByWarehouseIdAndCode(Long warehouseId, String code);

    boolean existsByWarehouseIdAndCode(Long warehouseId, String code);

    List<StorageBin> findAllByWarehouseIdOrderByCodeAsc(Long warehouseId);

    List<StorageBin> findAllByWarehouseIdAndStatusOrderByCodeAsc(Long warehouseId, BinStatus status);

    /**
     * Locks the bin row for the duration of the transaction. Occupancy is a
     * read-modify-write on a shared counter, so concurrent intakes into the
     * same bin must serialise or the total drifts.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from StorageBin b where b.id = :id")
    Optional<StorageBin> findByIdForUpdate(@Param("id") Long id);

    @Query("""
            select b from StorageBin b
            join fetch b.warehouse
            where b.status = com.warehouse.grain.catalog.domain.BinStatus.AVAILABLE
              and b.capacityKg - b.occupiedKg > 0
            order by b.capacityKg - b.occupiedKg desc
            """)
    List<StorageBin> findBinsWithFreeSpace();
}
