package com.parcellocker.dpc.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
@ConditionalOnProperty(
        name = "app.locker-sync.enabled",
        havingValue = "true"
)
public class LockerSnapshotClient {

    private final JsonMapper mapper;
    private final HttpClient http;
    private final URI url;
    private final String token;
    private final Duration timeout;

    public LockerSnapshotClient(
            JsonMapper mapper,
            @Value("${app.locker-sync.url}") String url,
            @Value("${app.locker-sync.token}") String token,
            @Value("${app.locker-sync.timeout-ms}") long timeoutMs) {

        if (timeoutMs <= 0) {
            throw new IllegalArgumentException(
                    "Invalid locker synchronization timeout");
        }

        if (token.isBlank()) {
            throw new IllegalArgumentException(
                    "WEB_INTERNAL_TOKEN is required");
        }

        this.mapper = mapper;
        this.url = URI.create(url);
        this.token = token;
        this.timeout = Duration.ofMillis(timeoutMs);

        this.http = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public List<LockerSnapshot.CellRow> fetch()
            throws IOException, InterruptedException {

        HttpRequest request = HttpRequest.newBuilder()
                .uri(url)
                .timeout(timeout)
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();

        HttpResponse<String> response = http.send(
                request,
                HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            throw new IOException(
                    "Web Backend returned HTTP "
                            + response.statusCode());
        }

        validateJsonTypes(mapper.readTree(response.body()));

        LockerSnapshot snapshot = mapper.readValue(
                response.body(),
                LockerSnapshot.class);

        if (snapshot == null) {
            throw new IllegalArgumentException(
                    "Missing locker snapshot");
        }

        return snapshot.validatedRows();
    }

    private void validateJsonTypes(JsonNode root) {

        if (root == null
                || !root.isObject()
                || !root.path("lockers").isArray()) {

            throw new IllegalArgumentException(
                    "Invalid locker snapshot JSON");
        }

        JsonNode lockers = root.path("lockers");

        for (int i = 0; i < lockers.size(); i++) {

            JsonNode locker = lockers.get(i);

            if (!locker.isObject()
                    || !locker.path("locker_id").isString()
                    || !locker.path("cells").isArray()) {

                throw new IllegalArgumentException(
                        "Invalid locker JSON");
            }

            JsonNode cells = locker.path("cells");

            for (int j = 0; j < cells.size(); j++) {

                JsonNode cell = cells.get(j);

                if (!cell.isObject()
                        || !cell.path("size").isString()
                        || !cell.path("total").isIntegralNumber()
                        || !cell.path("total").canConvertToInt()
                        || !cell.path("used").isIntegralNumber()
                        || !cell.path("used").canConvertToInt()) {

                    throw new IllegalArgumentException(
                            "Invalid cell JSON");
                }
            }
        }
    }
}
