package com.warehouse.grain.config;

import com.warehouse.grain.catalog.repository.GrainTypeRepository;
import com.warehouse.grain.catalog.repository.StorageBinRepository;
import com.warehouse.grain.condition.domain.ReadingSource;
import com.warehouse.grain.condition.service.ConditionReadingService;
import com.warehouse.grain.condition.service.ConditionReadingService.RecordReadingCommand;
import com.warehouse.grain.dispatch.domain.PickingStrategy;
import com.warehouse.grain.dispatch.service.DispatchService;
import com.warehouse.grain.dispatch.service.DispatchService.CreateOrderCommand;
import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.GrainLot;
import com.warehouse.grain.lot.repository.GrainLotRepository;
import com.warehouse.grain.lot.service.LotCommands.IntakeCommand;
import com.warehouse.grain.lot.service.LotService;
import com.warehouse.grain.quality.domain.InspectionType;
import com.warehouse.grain.quality.service.QualityInspectionService;
import com.warehouse.grain.quality.service.QualityInspectionService.RecordInspectionCommand;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Populates a development database with a realistic spread of lots.
 *
 * <p>Everything goes through the normal services rather than straight into the
 * tables. Seeding with raw SQL would leave lots without ledger entries and bins
 * whose occupancy did not match their contents, which is exactly the kind of
 * inconsistency the rest of the system is built to prevent.
 *
 * <p>Runs only under the {@code dev} profile, and only when the database has no
 * lots yet, so restarting never duplicates anything.
 */
@Component
@Profile("dev")
@ConditionalOnProperty(prefix = "app.demo-data", name = "enabled", havingValue = "true",
        matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class DemoDataSeeder implements ApplicationRunner {

    private final GrainLotRepository lotRepository;
    private final GrainTypeRepository grainTypeRepository;
    private final StorageBinRepository binRepository;
    private final LotService lotService;
    private final ConditionReadingService readingService;
    private final QualityInspectionService inspectionService;
    private final DispatchService dispatchService;

    @Override
    public void run(ApplicationArguments args) {
        if (lotRepository.count() > 0) {
            log.info("Demo data skipped: {} lot(s) already present", lotRepository.count());
            return;
        }

        log.info("Seeding demo data");
        LocalDate today = LocalDate.now();

        for (DemoLot demo : demoLots()) {
            try {
                seed(demo, today);
            } catch (RuntimeException ex) {
                log.error("Could not seed demo lot for {}", demo.grainCode(), ex);
            }
        }

        seedDispatchOrder();
        log.info("Demo data seeded: {} lots", lotRepository.count());
    }

    private void seed(DemoLot demo, LocalDate today) {
        Long grainTypeId = grainTypeRepository.findByCode(demo.grainCode()).orElseThrow().getId();
        var bin = binRepository.findAll().stream()
                .filter(b -> b.getCode().equals(demo.binCode()))
                .findFirst().orElseThrow();

        LocalDate intakeDate = today.minusDays(demo.daysAgo());

        GrainLot lot = lotService.intake(new IntakeCommand(
                grainTypeId,
                bin.getWarehouse().getId(),
                bin.getId(),
                demo.supplierId(),
                demo.quantityKg(),
                intakeDate.minusDays(14),
                intakeDate,
                demo.startMoisture(),
                demo.startTemperature(),
                demo.notes()));

        seedReadings(lot.getId(), demo, intakeDate);

        // Inspect at intake so the lot is graded and out of quarantine, which is
        // what makes it available to the FIFO/FEFO planner.
        inspectionService.record(lot.getId(), new RecordInspectionCommand(
                InspectionType.INTAKE,
                Instant.now().minus(demo.daysAgo(), ChronoUnit.DAYS),
                demo.endMoisture(),
                demo.endTemperature(),
                demo.foreignMatterPct(),
                demo.brokenGrainsPct(),
                demo.insectDamagePct(),
                demo.mouldDamagePct(),
                demo.aflatoxinPpb(),
                demo.testWeightKgHl(),
                null, null,
                "Intake inspection at the weighbridge"));
    }

    /**
     * Lays down a reading series between intake and now, moving moisture and
     * temperature linearly from their starting to their ending values. Lots
     * whose figures drift upward exercise the trend factor in the risk model.
     */
    private void seedReadings(Long lotId, DemoLot demo, LocalDate intakeDate) {
        int points = 6;
        long spanDays = Math.max(1, ChronoUnit.DAYS.between(intakeDate, LocalDate.now()));

        for (int i = 0; i < points; i++) {
            double progress = (double) i / (points - 1);
            long daysAfterIntake = Math.round(spanDays * progress);

            BigDecimal moisture = interpolate(demo.startMoisture(), demo.endMoisture(), progress);
            BigDecimal temperature = interpolate(demo.startTemperature(), demo.endTemperature(), progress);

            // The final point is stamped "now" so it lands after the reading the
            // intake wrote. A reading older than the lot's newest is kept as
            // history but deliberately does not overwrite current condition, so
            // a series entirely in the past would leave the lot showing its
            // intake figures forever.
            boolean isLatest = i == points - 1;
            Instant recordedAt = isLatest
                    ? Instant.now()
                    : intakeDate.plusDays(daysAfterIntake)
                            .atStartOfDay(java.time.ZoneId.systemDefault()).toInstant();

            if (recordedAt.isAfter(Instant.now())) {
                continue;
            }
            readingService.record(lotId, new RecordReadingCommand(
                    moisture, temperature, null, null, recordedAt,
                    ReadingSource.SENSOR, "PROBE-" + demo.binCode()));
        }
    }

    private void seedDispatchOrder() {
        grainTypeRepository.findByCode("MAIZE").ifPresent(maize ->
                dispatchService.createOrder(new CreateOrderCommand(
                        maize.getId(), null, "Kaduna Flour Mills",
                        new BigDecimal("120000"), PickingStrategy.FEFO,
                        GrainGrade.B, LocalDate.now().plusDays(10))));
    }

    private BigDecimal interpolate(BigDecimal from, BigDecimal to, double progress) {
        return from.add(to.subtract(from).multiply(BigDecimal.valueOf(progress)))
                .setScale(2, java.math.RoundingMode.HALF_UP);
    }

    /**
     * The demo set spans the range the system is built to tell apart: sound
     * grain in an aerated silo, a lot slowly picking up moisture, an old but
     * stable lot, and one bad enough to be rejected on arrival.
     */
    private List<DemoLot> demoLots() {
        return List.of(
                new DemoLot("MAIZE", "SILO-A1", 1L, new BigDecimal("240000"), 95,
                        new BigDecimal("13.1"), new BigDecimal("13.0"),
                        new BigDecimal("19.0"), new BigDecimal("18.5"),
                        new BigDecimal("0.5"), new BigDecimal("1.4"), new BigDecimal("0.2"),
                        new BigDecimal("0.1"), new BigDecimal("1.5"), new BigDecimal("72.5"),
                        "Prime dry-season maize, aerated silo"),

                new DemoLot("MAIZE", "FS-01", 2L, new BigDecimal("160000"), 40,
                        new BigDecimal("13.8"), new BigDecimal("15.1"),
                        new BigDecimal("22.0"), new BigDecimal("27.5"),
                        new BigDecimal("1.6"), new BigDecimal("3.1"), new BigDecimal("1.1"),
                        new BigDecimal("1.2"), new BigDecimal("5.5"), new BigDecimal("69.0"),
                        "Flat store lot; moisture climbing since the rains"),

                new DemoLot("WHEAT", "SILO-A2", 3L, new BigDecimal("310000"), 210,
                        new BigDecimal("12.2"), new BigDecimal("12.4"),
                        new BigDecimal("18.0"), new BigDecimal("19.5"),
                        new BigDecimal("0.7"), new BigDecimal("1.8"), new BigDecimal("0.4"),
                        new BigDecimal("0.2"), new BigDecimal("2.0"), new BigDecimal("77.0"),
                        "Long-held wheat, stable conditions"),

                new DemoLot("PADDY", "SILO-A3", 4L, new BigDecimal("180000"), 60,
                        new BigDecimal("13.4"), new BigDecimal("13.9"),
                        new BigDecimal("21.0"), new BigDecimal("23.0"),
                        new BigDecimal("1.9"), new BigDecimal("4.2"), new BigDecimal("1.4"),
                        new BigDecimal("0.9"), new BigDecimal("6.5"), new BigDecimal("56.0"),
                        "Paddy from the irrigation scheme"),

                new DemoLot("SORGHUM", "BK-01", 5L, new BigDecimal("90000"), 130,
                        new BigDecimal("13.0"), new BigDecimal("14.6"),
                        new BigDecimal("24.0"), new BigDecimal("29.0"),
                        new BigDecimal("3.2"), new BigDecimal("5.8"), new BigDecimal("2.6"),
                        new BigDecimal("1.8"), new BigDecimal("9.0"), new BigDecimal("68.0"),
                        "Outdoor bunker, no aeration; watch closely"),

                new DemoLot("SOYBEAN", "SILO-N1", 2L, new BigDecimal("120000"), 25,
                        new BigDecimal("11.6"), new BigDecimal("11.8"),
                        new BigDecimal("17.0"), new BigDecimal("17.5"),
                        new BigDecimal("0.6"), new BigDecimal("1.5"), new BigDecimal("0.3"),
                        new BigDecimal("0.2"), new BigDecimal("1.8"), new BigDecimal("74.5"),
                        "Clean soybean intake"),

                new DemoLot("MILLET", "FS-N1", 3L, new BigDecimal("70000"), 75,
                        new BigDecimal("12.4"), new BigDecimal("13.1"),
                        new BigDecimal("22.0"), new BigDecimal("24.5"),
                        new BigDecimal("2.1"), new BigDecimal("3.6"), new BigDecimal("1.2"),
                        new BigDecimal("0.7"), new BigDecimal("4.0"), new BigDecimal("67.0"),
                        "Millet held in the northern flat store"),

                new DemoLot("MAIZE", "QR-01", 5L, new BigDecimal("45000"), 5,
                        new BigDecimal("18.6"), new BigDecimal("18.9"),
                        new BigDecimal("29.0"), new BigDecimal("30.5"),
                        new BigDecimal("4.8"), new BigDecimal("8.2"), new BigDecimal("4.1"),
                        new BigDecimal("3.6"), new BigDecimal("28.0"), new BigDecimal("62.0"),
                        "Rejected on arrival: over critical moisture and aflatoxin ceiling"));
    }

    private record DemoLot(
            String grainCode,
            String binCode,
            Long supplierId,
            BigDecimal quantityKg,
            int daysAgo,
            BigDecimal startMoisture,
            BigDecimal endMoisture,
            BigDecimal startTemperature,
            BigDecimal endTemperature,
            BigDecimal foreignMatterPct,
            BigDecimal brokenGrainsPct,
            BigDecimal insectDamagePct,
            BigDecimal mouldDamagePct,
            BigDecimal aflatoxinPpb,
            BigDecimal testWeightKgHl,
            String notes) {
    }
}
