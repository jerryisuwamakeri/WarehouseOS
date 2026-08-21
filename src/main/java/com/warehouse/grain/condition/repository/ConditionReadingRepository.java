package com.warehouse.grain.condition.repository;

import com.warehouse.grain.condition.domain.ConditionReading;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface ConditionReadingRepository extends JpaRepository<ConditionReading, Long> {

    // Responses name the lot and bin, and mapping happens after the transaction
    // closes, so both associations are fetched up front rather than lazily.
    @EntityGraph(attributePaths = {"grainLot", "storageBin"})
    Page<ConditionReading> findByGrainLotIdOrderByRecordedAtDesc(Long lotId, Pageable pageable);

    @EntityGraph(attributePaths = {"grainLot", "storageBin"})
    List<ConditionReading> findByGrainLotIdAndRecordedAtBetweenOrderByRecordedAtAsc(
            Long lotId, Instant from, Instant to);

    /**
     * Most recent readings for a lot, newest first. The spoilage engine uses
     * these to work out whether moisture is rising or falling.
     */
    @Query("""
            select r from ConditionReading r
            where r.grainLot.id = :lotId and r.moisturePct is not null
            order by r.recordedAt desc
            """)
    List<ConditionReading> findRecentMoistureReadings(@Param("lotId") Long lotId, Pageable pageable);

    @Query("""
            select r from ConditionReading r
            where r.storageBin.id = :binId
            order by r.recordedAt desc
            """)
    List<ConditionReading> findRecentByBin(@Param("binId") Long binId, Pageable pageable);
}
