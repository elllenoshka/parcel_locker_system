package com.parcellocker.dpc.api;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/v1/stream")
public class StreamScenarioController {

    private final String kafkaBootstrap;
    private final Path fixture;
    private final Path panelDirectory;
    private final Path dataDirectory;

    public StreamScenarioController(
            @Value("${kafka.bootstrap-servers:${KAFKA_BOOTSTRAP_SERVERS:kafka:9092}}")
            String kafkaBootstrap,
            @Value("${app.panel-events-file:/app/fixtures/locker-events.jsonl}")
            String fixture,
            @Value("${app.panel-dir:/data/panel}")
            String panelDirectory) {

        this.kafkaBootstrap = kafkaBootstrap;
        this.fixture = Path.of(fixture);
        this.panelDirectory = Path.of(panelDirectory);
        this.dataDirectory = Path.of("/data");
    }

    public record ScenarioRequest(Boolean fresh) {}

    @PostMapping("/scenario")
    public synchronized Map<String, Object> scenario(
            @RequestBody(required = false) ScenarioRequest request) {

        boolean fresh = request != null
                && Boolean.TRUE.equals(request.fresh());

        String topic = "locker-events-scenario-"
                + UUID.randomUUID().toString().replace("-", "");

        try {
            if (!Files.isRegularFile(fixture)) {
                throw new IOException(
                        "Scenario fixture not found: " + fixture);
            }

            if (fresh) {
                clearDirectory(panelDirectory);
            }

            Files.createDirectories(dataDirectory);
            Files.createDirectories(panelDirectory);

            List<String> events = Files.readAllLines(
                    fixture, StandardCharsets.UTF_8).stream()
                    .filter(line -> !line.isBlank())
                    .toList();

            createTopic(topic);
            publishEvents(topic, events);

            Path checkpoint = dataDirectory.resolve(
                    "checkpoint-" + topic);

            Path logFile = dataDirectory.resolve(
                    "stream-scenario-" + topic + ".log");

            List<String> command = List.of(
                    "/opt/spark/bin/spark-submit",
                    "--master", "spark://spark-master:7077",
                    "--deploy-mode", "client",
                    "--conf", "spark.driver.host=dpc",
                    "--conf", "spark.driver.bindAddress=0.0.0.0",
                    "--conf", "spark.jars.ivy=/data/ivy",
                    "--repositories",
                    "https://repo.maven.apache.org/maven2",
                    "--packages",
                    "org.apache.spark:spark-sql-kafka-0-10_2.13:4.2.0",
                    "--executor-memory", "512m",
                    "--executor-cores", "1",
                    "--total-executor-cores", "2",
                    "--class",
                    "com.parcellocker.analytics.LockerStreaming",
                    "/app/analytics.jar",
                    kafkaBootstrap,
                    checkpoint.toString(),
                    panelDirectory.toString(),
                    "available",
                    "10 minutes",
                    topic
            );

            Process process = new ProcessBuilder(command)
                    .directory(dataDirectory.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(logFile.toFile())
                    .start();

            boolean completed = process.waitFor(
                    Duration.ofMinutes(8).toMillis(),
                    TimeUnit.MILLISECONDS);

            if (!completed) {
                process.destroyForcibly();
                throw new IOException(
                        "Spark Streaming timed out. Log: " + logFile);
            }

            if (process.exitValue() != 0) {
                throw new IOException(
                        "Spark Streaming exited with code "
                        + process.exitValue()
                        + ". Log: " + logFile);
            }

            long resultCount;
            try (Stream<Path> files = Files.list(panelDirectory)) {
                resultCount = files
                        .filter(Files::isRegularFile)
                        .filter(path -> path.toString().endsWith(".json"))
                        .count();
            }

            return Map.of(
                    "ok", true,
                    "topic", topic,
                    "events_sent", events.size(),
                    "panel_rows", resultCount,
                    "fresh", fresh
            );

        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Scenario interrupted", exception);

        } catch (Exception exception) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Scenario failed: " + exception.getMessage(),
                    exception);
        }
    }

    private void createTopic(String topic) throws Exception {
        Properties properties = new Properties();
        properties.put(
                "bootstrap.servers", kafkaBootstrap);

        try (AdminClient admin = AdminClient.create(properties)) {
            admin.createTopics(List.of(
                    new NewTopic(topic, 1, (short) 1)
            )).all().get(30, TimeUnit.SECONDS);
        }
    }

    private void publishEvents(
            String topic, List<String> events) throws Exception {

        Properties properties = new Properties();
        properties.put(
                "bootstrap.servers", kafkaBootstrap);
        properties.put(
                "key.serializer", StringSerializer.class.getName());
        properties.put(
                "value.serializer", StringSerializer.class.getName());
        properties.put("acks", "all");

        try (KafkaProducer<String, String> producer =
                     new KafkaProducer<>(properties)) {

            for (String event : events) {
                producer.send(
                        new ProducerRecord<>(topic, event)
                ).get(30, TimeUnit.SECONDS);
            }

            producer.flush();
        }
    }

    private void clearDirectory(Path directory)
            throws IOException {

        if (!Files.exists(directory)) {
            return;
        }

        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths
                    .sorted(Comparator.reverseOrder())
                    .toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
