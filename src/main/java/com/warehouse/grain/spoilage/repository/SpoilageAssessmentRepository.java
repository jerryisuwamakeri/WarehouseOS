package com.warehouse.grain.spoilage.repository;

import com.warehouse.grain.spoilage.domain.SpoilageAssessment;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SpoilageAssessmentRepository extends JpaRepository<SpoilageAssessment, Long> {

    @EntityGraph(attributePaths = "grainLot")
    Page<SpoilageAssessment> findByGrainLotIdOrderByAssessedAtDesc(Long lotId, Pageable pageable);

    @EntityGraph(attributePaths = "grainLot")
    Optional<SpoilageAssessment> findFirstByGrainLotIdOrderByAssessedAtDesc(Long lotId);
}
