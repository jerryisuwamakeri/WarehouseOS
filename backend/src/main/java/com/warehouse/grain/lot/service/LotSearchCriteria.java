package com.warehouse.grain.lot.service;

import com.warehouse.grain.lot.domain.GrainGrade;
import com.warehouse.grain.lot.domain.LotStatus;
import com.warehouse.grain.spoilage.domain.RiskLevel;

import java.time.LocalDate;

/**
 * Inventory filter. Every field is optional; nulls are ignored, so the empty criteria object
 * returns everything.
 *
 * @param search        free text matched against lot code and supplier name
 * @param excludeClosed drops depleted and disposed lots, which is what an
 *                      operator normally means by "show me stock"
 */
public record LotSearchCriteria(
        String search,
        Long grainTypeId,
        Long warehouseId,
        Long storageBinId,
        Long supplierId,
        LotStatus status,
        GrainGrade grade,
        RiskLevel riskLevel,
        LocalDate intakeFrom,
        LocalDate intakeTo,
        LocalDate expiringBefore,
        Boolean excludeClosed) {

    public static LotSearchCriteria empty() {
        return new LotSearchCriteria(null, null, null, null, null, null, null, null,
                null, null, null, Boolean.TRUE);
    }
}
