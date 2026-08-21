package com.warehouse.grain.dispatch.repository;

import com.warehouse.grain.dispatch.domain.DispatchOrder;
import com.warehouse.grain.dispatch.domain.DispatchStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Optional;

public interface DispatchOrderRepository extends JpaRepository<DispatchOrder, Long> {

    Optional<DispatchOrder> findByOrderCode(String orderCode);

    boolean existsByOrderCode(String orderCode);

    Page<DispatchOrder> findByStatusInOrderByRequiredByAsc(
            Collection<DispatchStatus> statuses, Pageable pageable);

    /** Locks the order so two operators cannot allocate against it at once. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from DispatchOrder o where o.id = :id")
    Optional<DispatchOrder> findByIdForUpdate(@Param("id") Long id);

    @Query("""
            select o from DispatchOrder o
            left join fetch o.allocations a
            left join fetch a.grainLot
            where o.id = :id
            """)
    Optional<DispatchOrder> findWithAllocations(@Param("id") Long id);
}
