package com.st_albanito.solarsizer.simulation;

import java.math.BigDecimal;

public record simulationMonthlyDto(
        Short month,
        String monthName,
        Integer daysInMonth,
        BigDecimal pvKwh,
        BigDecimal loadKwh,
        BigDecimal gridImportKwh,
        BigDecimal gridExportKwh,
        BigDecimal unmetLoadKwh,
        BigDecimal avgBatterySocPct
) {
}
