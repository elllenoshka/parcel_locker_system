package com.parcellocker.dpc.api;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import com.parcellocker.dpc.service.FencingService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(
        name = "app.coordinator-enabled",
        havingValue = "true")
public class CoordinatorController {

    private static final Logger log =
            LoggerFactory.getLogger(CoordinatorController.class);

    private static final String KEY =
            encode("/dpc/cell-allocator");

    private static final int TTL = 5;

    private final String endpoint;
    private final String instance;
    private final JsonMapper mapper;
    private final FencingService fencing;

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor();

    private String leaseId;
    private volatile long activeGeneration = 0;

    public CoordinatorController(
            @Value("${app.etcd-url:http://etcd:2379}")
            String endpoint,
            @Value("${app.coordinator-id:coordinator-a}")
            String instance,
            JsonMapper mapper,
            FencingService fencing) {

        this.endpoint = endpoint;
        this.instance = instance;
        this.mapper = mapper;
        this.fencing = fencing;
    }

    public record CoordinatorState(
            String owner,
            long generation,
            String instance,
            boolean is_owner,
            int ttl_seconds) {}

    public record Permit(String owner, long generation) {}

    public Permit currentPermit() {
        return new Permit(instance, activeGeneration);
    }

    @PostConstruct
    public void start() {
        executor.scheduleWithFixedDelay(
                this::coordinate, 0, 1, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void stop() {
        activeGeneration = 0;
        executor.shutdownNow();
    }

    private void coordinate() {
        try {
            JsonNode current = readRole();

            if (leaseId != null) {
                if (current == null
                        || !leaseId.equals(
                        current.path("lease").asText())) {
                    leaseId = null;
                    activeGeneration = 0;
                } else {
                    JsonNode renewed = post(
                            "/v3/lease/keepalive",
                            Map.of("ID", leaseId));

                    if (renewed.path("result")
                            .path("TTL").asLong() > 0) {

                        long generation = current
                                .path("create_revision").asLong();

                        if (activeGeneration != generation) {
                            registerGeneration(generation);
                        }

                        return;
                    }

                    leaseId = null;
                    activeGeneration = 0;
                }
            }

            if (current != null) {
                return;
            }

            JsonNode granted = post(
                    "/v3/lease/grant",
                    Map.of("TTL", "5"));

            String candidate = granted.path("ID").asText();

            JsonNode transaction = post(
                    "/v3/kv/txn",
                    Map.of(
                            "compare", List.of(Map.of(
                                    "key", KEY,
                                    "target", "VERSION",
                                    "result", "EQUAL",
                                    "version", "0")),
                            "success", List.of(Map.of(
                                    "request_put", Map.of(
                                            "key", KEY,
                                            "value", encode(instance),
                                            "lease", candidate))),
                            "failure", List.of()));

            if (transaction.path("succeeded").asBoolean()) {
                leaseId = candidate;

                long generation = transaction.path("header")
                        .path("revision").asLong();

                registerGeneration(generation);

            } else {
                post("/v3/lease/revoke",
                        Map.of("ID", candidate));
            }

        } catch (Exception e) {
            activeGeneration = 0;
            log.warn("Coordinator {}: {}", instance, e.getMessage());
        }
    }

    private void registerGeneration(long generation) {

        // Новий власник реєструє покоління в PostgreSQL.
        if (fencing.register(instance, generation)) {
            activeGeneration = generation;

            log.info("Coordinator {} registered generation={}",
                    instance, generation);
        } else {
            activeGeneration = 0;

            log.warn("Generation {} was rejected", generation);
        }
    }

    @GetMapping("/v1/coordinator")
    public CoordinatorState status() throws Exception {
        JsonNode role = readRole();

        if (role == null) {
            return new CoordinatorState(
                    null, 0, instance, false, TTL);
        }

        String owner = decode(role.path("value").asText());

        long generation =
                role.path("create_revision").asLong();

        return new CoordinatorState(
                owner,
                generation,
                instance,
                instance.equals(owner),
                TTL);
    }

    private JsonNode readRole() throws Exception {
        JsonNode response = post(
                "/v3/kv/range",
                Map.of("key", KEY));

        JsonNode values = response.path("kvs");

        return values.size() == 0 ? null : values.get(0);
    }

    private JsonNode post(String path, Object body)
            throws Exception {

        HttpURLConnection connection =
                (HttpURLConnection) URI.create(
                        endpoint + path).toURL().openConnection();

        connection.setRequestMethod("POST");
        connection.setConnectTimeout(1500);
        connection.setReadTimeout(1500);
        connection.setDoOutput(true);
        connection.setRequestProperty(
                "Content-Type", "application/json");

        try {
            byte[] data = mapper.writeValueAsString(body)
                    .getBytes(StandardCharsets.UTF_8);

            try (var output = connection.getOutputStream()) {
                output.write(data);
            }

            try (var reader = new BufferedReader(
                    new InputStreamReader(
                            connection.getInputStream(),
                            StandardCharsets.UTF_8))) {

                String response = reader.readLine();

                if (response == null) {
                    throw new IllegalStateException(
                            "Empty etcd response");
                }

                return mapper.readTree(response);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String encode(String value) {
        return Base64.getEncoder().encodeToString(
                value.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(String value) {
        return new String(
                Base64.getDecoder().decode(value),
                StandardCharsets.UTF_8);
    }
}
