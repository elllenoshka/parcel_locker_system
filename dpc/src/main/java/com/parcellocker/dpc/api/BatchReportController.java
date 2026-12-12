
package com.parcellocker.dpc.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1/reports/main")
public class BatchReportController {

    private final Path reportDirectory;

    public BatchReportController(
            @Value("${app.report-json-dir:data/dpc-report-json}")
            String reportJsonDir) {
        this.reportDirectory = Path.of(reportJsonDir);
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> getReport() {
        if (!Files.isDirectory(reportDirectory)) {
            return ResponseEntity.ok(
                    "{\"status\":\"NOT_READY\",\"items\":[]}");
        }

        List<String> items = new ArrayList<>();

        try (Stream<Path> files = Files.list(reportDirectory)) {
            List<Path> parts = files
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName()
                            .toString().startsWith("part-"))
                    .filter(path -> path.getFileName()
                            .toString().endsWith(".json"))
                    .sorted()
                    .toList();

            for (Path part : parts) {
                for (String line : Files.readAllLines(
                        part, StandardCharsets.UTF_8)) {
                    if (!line.isBlank()) {
                        items.add(line);
                    }
                }
            }
        } catch (IOException e) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Cannot read Spark report", e);
        }

        String status = items.isEmpty() ? "NOT_READY" : "READY";
        String json = "{\"status\":\"" + status
                + "\",\"items\":[" + String.join(",", items) + "]}";

        return ResponseEntity.ok(json);
    }
}
