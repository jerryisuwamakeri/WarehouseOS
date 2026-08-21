package com.warehouse.grain.dispatch.repository;

import com.warehouse.grain.dispatch.domain.DispatchOrder;
import com.warehouse.grain.dispatch.domain.DispatchStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Optional;

public interface DispatchOrderRepository extends JpaRepository<DispatchOrder, Long> {

    Optional<DispatchOrder> findByOrderCode(String orderCode);

    @EntityGraph(attributePaths = {"grainType", "warehouse"})
    Page<DispatchOrder> findAllBy(Pageable pageable);

    boolean existsByOrderCode(String orderCode);

    // List rows name the commodity and site.
    @EntityGraph(attributePaths = {"grainType", "warehouse"})
    Page<DispatchOrder> findByStatusInOrderByRequiredByAsc(
            Collection<DispatchStatus> statuses, Pageable pageable);

    /** Locks the order so two operators cannot allocate against it at once. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from DispatchOrder o where o.id = :id")
    Optional<DispatchOrder> findByIdForUpdate(@Param("id") Long id);

    /**
     * Loads an order with everything a detail response names, including the bin
     * each picked lot sits in. Responses are assembled after the transaction
     * closes, so none of it may be left to lazy loading.
     */
    @Query("""
            select distinct o from DispatchOrder o
            join fetch o.grainType
            left join fetch o.warehouse
            left join fetch o.allocations a
            left join fetch a.grainLot l
            left join fetch l.storageBin
            where o.id = :id
            """)
    Optional<DispatchOrder> findWithAllocations(@Param("id") Long id);
}
