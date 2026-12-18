package com.parcellocker.dpc.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/panel")
public class PanelController {

    private final Path panelDirectory;
    private final Path eventsFile;
    private final JsonMapper mapper;

    public PanelController(
            @Value("${app.panel-dir:/data/panel}")
            String panelDirectory,
            @Value("${app.panel-events-file:/app/fixtures/locker-events.jsonl}")
            String eventsFile,
            JsonMapper mapper) {

        this.panelDirectory = Path.of(panelDirectory);
        this.eventsFile = Path.of(eventsFile);
        this.mapper = mapper;
    }

    public record PanelRow(
            String locker_id,
            String window_start,
            String window_end,
            long drop_count,
            long pickup_count) {}

    private record Event(
            String event_id,
            String parcel_id,
            String locker_id,
            String size,
            String kind,
            String event_time) {}

    private record Key(String lockerId, Instant start) {}

    private static final Comparator<PanelRow> ORDER =
            Comparator.comparing(PanelRow::window_start)
                    .thenComparing(PanelRow::locker_id);

    @GetMapping
    public Map<String, List<PanelRow>> panel() throws IOException {
        List<PanelRow> rows = new ArrayList<>();

        if (Files.isDirectory(panelDirectory)) {
            try (Stream<Path> files = Files.list(panelDirectory)) {
                for (Path file : files
                        .filter(Files::isRegularFile)
                        .filter(p -> p.toString().endsWith(".json"))
                        .toList()) {

                    rows.add(mapper.readValue(
                            Files.readString(file), PanelRow.class));
                }
            }
        }

        rows.sort(ORDER);
        return Map.of("items", rows);
    }

    @GetMapping("/batch")
    public Map<String, List<PanelRow>> batch() throws IOException {
        Map<Key, long[]> counts = new HashMap<>();

        // О5.1 та О5.5 — усунення дублікатів у скінченному
        // контрольному наборі подій за стабільним event_id.
        Set<String> processedEventIds = new HashSet<>();

        Instant maxEventTime = null;

        for (String line : Files.readAllLines(eventsFile)) {
            if (line.isBlank()) {
                continue;
            }

            Event event = mapper.readValue(line, Event.class);

            if (event.event_time() == null
                    || event.event_id() == null
                    || event.event_id().isBlank()
                    || event.locker_id() == null
                    || !("drop".equals(event.kind())
                    || "pickup".equals(event.kind()))) {
                continue;
            }

            Instant time = Instant.parse(event.event_time());

            if (maxEventTime == null || time.isAfter(maxEventTime)) {
                maxEventTime = time;
            }

            // Повторна подія не змінює результат.
            if (!processedEventIds.add(event.event_id())) {
                continue;
            }

            Instant start = time.truncatedTo(ChronoUnit.HOURS);

            Key key = new Key(event.locker_id(), start);

            long[] values = counts.computeIfAbsent(
                    key, ignored -> new long[2]);

            if ("drop".equals(event.kind())) {
                values[0]++;
            } else {
                values[1]++;
            }
        }

        List<PanelRow> rows = new ArrayList<>();

        if (maxEventTime == null) {
            return Map.of("items", rows);
        }

        Instant watermark = maxEventTime.minus(
                10, ChronoUnit.MINUTES);

        for (var entry : counts.entrySet()) {
            Key key = entry.getKey();

            Instant end = key.start().plus(1, ChronoUnit.HOURS);

            if (!end.isAfter(watermark)) {
                long[] values = entry.getValue();

                rows.add(new PanelRow(
                        key.lockerId(),
                        key.start().toString(),
                        end.toString(),
                        values[0],
                        values[1]));
            }
        }

        rows.sort(ORDER);

        return Map.of("items", rows);
    }
}
