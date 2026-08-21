package com.warehouse.grain.quality.repository;

import com.warehouse.grain.quality.domain.QualityInspection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface QualityInspectionRepository extends JpaRepository<QualityInspection, Long> {

    // The lot is named in every response and mapped outside the transaction.
    @EntityGraph(attributePaths = "grainLot")
    Page<QualityInspection> findByGrainLotIdOrderByInspectedAtDesc(Long lotId, Pageable pageable);

    @EntityGraph(attributePaths = "grainLot")
    Optional<QualityInspection> findFirstByGrainLotIdOrderByInspectedAtDesc(Long lotId);

    long countByGrainLotId(Long lotId);
}
