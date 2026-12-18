package com.parcellocker.dpc.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import com.parcellocker.dpc.api.DropOffRequest;
import com.parcellocker.dpc.repository.DropOffRepository;

import tools.jackson.databind.json.JsonMapper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class DropOffProcessor {

    private static final Logger log =
            LoggerFactory.getLogger(DropOffProcessor.class);

    private final DropOffRepository dropOffs;
    private final CellAllocator allocator;
    private final JsonMapper mapper;

    private final long slowMinMs;
    private final long slowMaxMs;

    private final String executionMode;
    private final String rayGatewayUrl;
    private final String apiToken;

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public DropOffProcessor(
            DropOffRepository dropOffs,
            CellAllocator allocator,
            JsonMapper mapper,
            @Value("${app.slow-call-min-ms}") long slowMinMs,
            @Value("${app.slow-call-max-ms}") long slowMaxMs,
            @Value("${app.execution-mode:local}") String executionMode,
            @Value("${app.ray.gateway-url:http://ray-head:8090}")
            String rayGatewayUrl,
            @Value("${app.api-token}") String apiToken,
            @Value("${app.coordinator-enabled:false}")
            boolean coordinatorEnabled) {

        this.dropOffs = dropOffs;
        this.allocator = allocator;
        this.mapper = mapper;
        this.slowMinMs = slowMinMs;
        this.slowMaxMs = slowMaxMs;

        this.executionMode =
                executionMode.trim().toLowerCase(Locale.ROOT);

        this.rayGatewayUrl = rayGatewayUrl;
        this.apiToken = apiToken;

        if (!this.executionMode.equals("local")
                && !this.executionMode.equals("ray")) {

            throw new IllegalArgumentException(
                    "Execution mode must be local or ray");
        }

        if (this.executionMode.equals("ray") && coordinatorEnabled) {
            throw new IllegalArgumentException(
                    "Ray and coordinator modes must run separately");
        }
    }

    public void process(DropOffRequest request) {

        try {
            dropOffs.updateState(
                    request.dropId(), "processing", null);

            if ("ray".equals(executionMode)) {

                submitToRay(request);

                return;
            }

            long callStarted = System.nanoTime();

            registerShipment();

            long callDurationMs =
                    (System.nanoTime() - callStarted) / 1_000_000;

            log.info(
                    "DPC_SLOW_CALL drop_id={} duration_ms={}",
                    request.dropId(),
                    callDurationMs
            );

            allocator.allocate(request);

        } catch (InterruptedException e) {

            Thread.currentThread().interrupt();

            fail(request, "interrupted");

        } catch (IOException | RuntimeException e) {

            log.error(
                    "drop-off {} failed",
                    request.dropId(),
                    e
            );

            fail(request, e.getMessage());
        }
    }

    private void submitToRay(DropOffRequest request)
            throws IOException, InterruptedException {

        String body = mapper.writeValueAsString(
                Map.of(
                        "drop_id", request.dropId(),
                        "parcel_id", request.parcelId(),
                        "locker_id", request.lockerId(),
                        "size", request.size()
                )
        );

        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(rayGatewayUrl + "/submit"))
                .timeout(Duration.ofSeconds(110))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiToken)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response = http.send(
                httpRequest,
                HttpResponse.BodyHandlers.ofString()
        );

        if (response.statusCode() != 200) {
            throw new IllegalStateException(
                    "Ray gateway returned " + response.statusCode());
        }

        var result = mapper.readTree(response.body());

        String decision = result.path("decision").asText();

        if (!request.dropId().equals(
                result.path("drop_id").asText())) {

            throw new IllegalStateException(
                    "Ray returned a different drop_id");
        }

        if (!decision.equals("done")
                && !decision.equals("rejected")) {

            throw new IllegalStateException(
                    "Invalid Ray decision");
        }

        var stored = dropOffs.findById(request.dropId())
                .orElseThrow();

        if (!stored.state().equals(decision)) {
            throw new IllegalStateException(
                    "Ray decision differs from stored state");
        }

        log.info(
                "DPC_RAY_TASK_DONE drop_id={} decision={} replayed={} task_id={}",
                request.dropId(),
                decision,
                result.path("replayed").asBoolean(),
                result.path("task_id").asText()
        );
    }

    private void registerShipment()
            throws InterruptedException {

        Thread.sleep(
                ThreadLocalRandom.current()
                        .nextLong(slowMinMs, slowMaxMs + 1));
    }

    private void fail(DropOffRequest request, String reason) {

        try {

            if ("ray".equals(executionMode)) {

                dropOffs.markFailedIfPending(
                        request.dropId(), reason);

            } else {

                dropOffs.updateState(
                        request.dropId(), "failed", reason);
            }

        } catch (RuntimeException e) {

            log.error(
                    "cannot mark drop-off {} as failed",
                    request.dropId(),
                    e
            );
        }
    }
}
