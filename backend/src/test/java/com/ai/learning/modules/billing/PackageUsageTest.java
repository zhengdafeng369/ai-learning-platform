package com.ai.learning.modules.billing;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PackageUsageTest {
    @Test void monthlyWindowUsesOriginalAnniversaryAfterShortMonths() {
        LocalDate start = LocalDate.parse("2026-01-31");
        assertEquals(start, PackageUsage.monthlyStart(start, LocalDate.parse("2026-02-27")));
        assertEquals(LocalDate.parse("2026-02-28"), PackageUsage.monthlyStart(start, LocalDate.parse("2026-02-28")));
        assertEquals(LocalDate.parse("2026-02-28"), PackageUsage.monthlyStart(start, LocalDate.parse("2026-03-30")));
        assertEquals(LocalDate.parse("2026-03-31"), PackageUsage.monthlyStart(start, LocalDate.parse("2026-03-31")));
    }
}
