package com.parcellocker.dpc.reports;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.parcellocker.dpc.api.ReferenceReportController;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReferenceReportServiceTest {

    @Test
    void referenceReportHasExpectedCountsAndGroups() {
        var rows = new ReferenceReportService().calculate();
        assertEquals(7, rows.size());
        assertEquals(8, rows.stream().mapToLong(ReferenceReportService.ReportRow::parcelCount).sum());
        assertEquals(6, rows.stream().mapToLong(ReferenceReportService.ReportRow::pickedCount).sum());

        Map<String, ReferenceReportService.ReportRow> byKey = rows.stream()
                .collect(Collectors.toMap(
                        row -> row.lockerId() + ":" + row.day() + ":" + row.size(),
                        Function.identity()));
        var medium = byKey.get("locker-0001:2026-11-20:M");
        assertEquals(2, medium.parcelCount());
        assertEquals(1, medium.pickedCount());
        assertEquals(0, byKey.get("locker-0002:2026-11-21:L").pickedCount());
    }

    @Test
    void controllerUsesSameIndependentReference() {
        var response = new ReferenceReportController(new ReferenceReportService()).reference();
        assertEquals(7, response.get("items").size());
        assertEquals("locker-0001", response.get("items").getFirst().lockerId());
    }
}
