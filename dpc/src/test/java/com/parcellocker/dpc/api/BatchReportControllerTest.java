
package com.parcellocker.dpc.api;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BatchReportControllerTest {

    @Test
    void returnsNotReadyWhenReportIsMissing(@TempDir Path temp) {
        var controller = new BatchReportController(
                temp.resolve("missing").toString());

        var response = controller.getReport();

        assertEquals(200, response.getStatusCode().value());
        assertEquals(
                "{\"status\":\"NOT_READY\",\"items\":[]}",
                response.getBody());
    }

    @Test
    void readsReadyReport(@TempDir Path temp) throws Exception {
        Path reportDir = Files.createDirectory(
                temp.resolve("report"));

        Files.writeString(
                reportDir.resolve("part-00000.json"),
                "{\"locker_id\":\"locker-0001\",\"parcel_count\":2}\n");

        var controller = new BatchReportController(
                reportDir.toString());

        var response = controller.getReport();

        assertEquals(200, response.getStatusCode().value());
        assertEquals(
                "{\"status\":\"READY\",\"items\":["
                + "{\"locker_id\":\"locker-0001\",\"parcel_count\":2}]}",
                response.getBody());
    }
}
