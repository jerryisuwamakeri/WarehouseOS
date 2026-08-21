package com.warehouse.grain.catalog.repository;

import com.warehouse.grain.catalog.domain.GrainType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface GrainTypeRepository extends JpaRepository<GrainType, Long> {

    Optional<GrainType> findByCode(String code);

    boolean existsByCode(String code);

    List<GrainType> findAllByActiveTrueOrderByNameAsc();
}
