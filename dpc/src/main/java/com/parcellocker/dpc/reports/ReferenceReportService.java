package com.parcellocker.dpc.reports;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

/**
 * Small independent reference report for C11 DPC LR4 (O4.3).
 * No Spark dependencies: inputs are the same eight controlled parcels
 * used in dpc/analytics/fixtures. The chosen reporting day is UTC.
 */
@Service
public class ReferenceReportService {

    public record ReportRow(String lockerId, String day, String size, String address,
                            long parcelCount, long pickedCount) {}

    private record Key(String lockerId, LocalDate day, String size) {}

    public List<ReportRow> calculate() {
        Map<String, String> addresses = new HashMap<>();
        for (String[] row : readCsv("reports/lockers.csv", "locker_id,address,tz", 3)) {
            if (addresses.putIfAbsent(row[0], row[1]) != null) {
                throw new IllegalArgumentException("Duplicate locker: " + row[0]);
            }
        }

        Map<Key, long[]> counts = new HashMap<>();
        Set<String> parcels = new HashSet<>();
        for (String[] row : readCsv("reports/history.csv",
                "parcel_id,locker_id,size,dropped,picked,sender_id", 6)) {
            if (!parcels.add(row[0])) {
                throw new IllegalArgumentException("Duplicate parcel: " + row[0]);
            }
            if (!addresses.containsKey(row[1])) {
                throw new IllegalArgumentException("Unknown locker: " + row[1]);
            }
            if (!Set.of("S", "M", "L").contains(row[2])) {
                throw new IllegalArgumentException("Invalid size: " + row[2]);
            }
            Instant dropped = Instant.parse(row[3]);
            if (!row[4].isEmpty() && Instant.parse(row[4]).isBefore(dropped)) {
                throw new IllegalArgumentException("Pickup before drop: " + row[0]);
            }
            Key key = new Key(row[1], dropped.atOffset(ZoneOffset.UTC).toLocalDate(), row[2]);
            long[] acc = counts.computeIfAbsent(key, ignored -> new long[2]);
            acc[0]++;
            if (!row[4].isEmpty()) acc[1]++;
        }

        List<ReportRow> result = new ArrayList<>();
        for (var entry : counts.entrySet()) {
            Key key = entry.getKey();
            long[] n = entry.getValue();
            result.add(new ReportRow(key.lockerId(), key.day().toString(), key.size(),
                    addresses.get(key.lockerId()), n[0], n[1]));
        }
        result.sort(Comparator.comparing(ReportRow::lockerId)
                .thenComparing(ReportRow::day)
                .thenComparing(ReportRow::size));
        return List.copyOf(result);
    }

    private List<String[]> readCsv(String resource, String header, int columns) {
        InputStream input = getClass().getClassLoader().getResourceAsStream(resource);
        if (input == null) {
            throw new IllegalStateException("Missing bundled test data: " + resource);
        }
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8))) {
            if (!header.equals(reader.readLine())) {
                throw new IllegalArgumentException("Unexpected header in " + resource);
            }
            List<String[]> rows = new ArrayList<>();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                String[] pieces = line.split(",", -1);
                if (pieces.length != columns) {
                    throw new IllegalArgumentException("Malformed data in " + resource);
                }
                rows.add(pieces);
            }
            return rows;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read bundled test data: " + resource, e);
        }
    }
}
