package com.parcellocker.dpc.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1/reports/main")
public class BatchReportController {

    private final Path reportDirectory;
    private volatile String status = "NOT_READY";

    public BatchReportController(
            @Value("${app.report-json-dir:data/dpc-report-json}")
            String reportJsonDir) {
        this.reportDirectory = Path.of(reportJsonDir)
                .toAbsolutePath().normalize();
    }

    @PostMapping(value = "/refresh",
            produces = MediaType.APPLICATION_JSON_VALUE)
    public synchronized ResponseEntity<String> refresh() {
        if (!status.equals("RUNNING")) {
            status = "RUNNING";
            Thread.startVirtualThread(this::runReport);
        }

        return ResponseEntity.accepted()
                .body("{\"status\":\"RUNNING\"}");
    }

    private void runReport() {
        try {
            Path workDir = reportDirectory.getParent()
                    .resolve("spark-run-" + UUID.randomUUID());

            Files.createDirectories(workDir);

            Path history = workDir.resolve("history.csv");
            Path lockers = workDir.resolve("lockers.csv");

            Files.copy(Path.of("/app/fixtures/history.csv"), history);
            Files.copy(Path.of("/app/fixtures/lockers.csv"), lockers);

            Path historyParquet = workDir.resolve("history");
            Path lockersParquet = workDir.resolve("lockers");
            Path output = workDir.resolve("report");

            runSpark(
                    "com.parcellocker.analytics.SparkFixtureToParquet",
                    history.toString(),
                    lockers.toString(),
                    historyParquet.toString(),
                    lockersParquet.toString());

            runSpark(
                    "com.parcellocker.analytics.SparkBatchReport",
                    historyParquet.toString(),
                    lockersParquet.toString(),
                    output.toString());

            Path jsonDir = Path.of(output + "-json");

            Files.createDirectories(reportDirectory);

            try (Stream<Path> files = Files.list(jsonDir)) {
                Path part = files
                        .filter(Files::isRegularFile)
                        .filter(path -> path.getFileName()
                                .toString().startsWith("part-"))
                        .filter(path -> path.getFileName()
                                .toString().endsWith(".json"))
                        .findFirst()
                        .orElseThrow(() ->
                                new IOException("Missing Spark result"));

                Path pending = reportDirectory.resolve(".pending.json");

                Files.copy(part, pending,
                        StandardCopyOption.REPLACE_EXISTING);

                Files.move(pending,
                        reportDirectory.resolve("part-report.json"),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            }

            status = "READY";

        } catch (Exception e) {
            status = "FAILED";
            e.printStackTrace();

            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void runSpark(String className, String... args)
            throws IOException, InterruptedException {

        List<String> command = new ArrayList<>(List.of(
                "/opt/spark/bin/spark-submit",
                "--master", "spark://spark-master:7077",
                "--deploy-mode", "client",
                "--conf", "spark.driver.host=dpc",
                "--conf", "spark.driver.bindAddress=0.0.0.0",
                "--conf", "spark.sql.shuffle.partitions=4",
                "--executor-memory", "512m",
                "--executor-cores", "1",
                "--total-executor-cores", "2",
                "--class", className,
                "/app/analytics.jar"
        ));

        command.addAll(List.of(args));

        Process process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .start();

        try {
            if (!process.waitFor(4, TimeUnit.MINUTES)) {
                throw new IOException("Spark execution timeout");
            }

            if (process.exitValue() != 0) {
                throw new IOException(
                        "Spark failed: " + process.exitValue());
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public synchronized ResponseEntity<String> getReport() {
        if (status.equals("RUNNING") || status.equals("FAILED")) {
            return ResponseEntity.ok(
                    "{\"status\":\"" + status + "\",\"items\":[]}");
        }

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

        String resultStatus = items.isEmpty() && !status.equals("READY")
                ? "NOT_READY" : "READY";

        String json = "{\"status\":\"" + resultStatus
                + "\",\"items\":[" + String.join(",", items) + "]}";

        return ResponseEntity.ok(json);
    }
}
