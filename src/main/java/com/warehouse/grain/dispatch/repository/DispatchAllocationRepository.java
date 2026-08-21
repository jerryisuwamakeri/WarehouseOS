package com.warehouse.grain.dispatch.repository;

import com.warehouse.grain.dispatch.domain.AllocationStatus;
import com.warehouse.grain.dispatch.domain.DispatchAllocation;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface DispatchAllocationRepository extends JpaRepository<DispatchAllocation, Long> {

    List<DispatchAllocation> findByDispatchOrderIdOrderByPickSequenceAsc(Long orderId);

    List<DispatchAllocation> findByGrainLotIdAndStatusIn(
            Long lotId, Collection<AllocationStatus> statuses);
}
