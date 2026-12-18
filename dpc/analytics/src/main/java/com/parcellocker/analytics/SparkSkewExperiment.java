package com.parcellocker.analytics;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;

public final class SparkSkewExperiment {

    private SparkSkewExperiment() {}

    private static Path findCsv(Path directory) throws Exception {
        try (var files = Files.list(directory)) {
            return files
                    .filter(path -> path.getFileName().toString()
                            .startsWith("part-"))
                    .filter(path -> path.toString().endsWith(".csv"))
                    .findFirst()
                    .orElseThrow();
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException(
                    "Usage: SparkSkewExperiment "
                            + "history-parquet lockers-parquet mode output-directory");
        }

        String mode = args[2];

        if (!mode.equals("baseline") && !mode.equals("aqe-skew")) {
            throw new IllegalArgumentException("Unknown mode: " + mode);
        }

        boolean skewOptimization = mode.equals("aqe-skew");

        Path outputDirectory = Path.of(args[3]);
        Files.createDirectories(outputDirectory);

        SparkSession spark = SparkSession.builder()
                .appName("C11 LR4 Skew Experiment " + mode)
                .getOrCreate();

        try {
            spark.conf().set("spark.sql.session.timeZone", "UTC");

            spark.conf().set("spark.sql.shuffle.partitions", "8");
            spark.conf().set("spark.sql.adaptive.enabled", "true");

            spark.conf().set(
                    "spark.sql.adaptive.coalescePartitions.enabled", "false");

            spark.conf().set(
                    "spark.sql.autoBroadcastJoinThreshold", "-1");

            spark.conf().set(
                    "spark.sql.adaptive.autoBroadcastJoinThreshold", "-1");

            spark.conf().set(
                    "spark.sql.adaptive.skewJoin.enabled",
                    Boolean.toString(skewOptimization));

            spark.conf().set(
                    "spark.sql.adaptive.skewJoin.skewedPartitionFactor", "3.0");

            spark.conf().set(
                    "spark.sql.adaptive.skewJoin.skewedPartitionThresholdInBytes",
                    "65536");

            spark.conf().set(
                    "spark.sql.adaptive.advisoryPartitionSizeInBytes",
                    "32768");

            Dataset<Row> history = spark.read().parquet(args[0]);
            Dataset<Row> lockers = spark.read().parquet(args[1]);

            Dataset<Row> report = SparkBatchReport.build(history, lockers);

            System.out.println("Experiment mode: " + mode);
            System.out.println("Skew optimization: " + skewOptimization);
            System.out.println("Shuffle partitions: 8");

            System.out.println("INITIAL PHYSICAL PLAN");
            report.explain("formatted");

            spark.sparkContext().setJobGroup(
                    "lr4-report",
                    "LR4 batch report experiment",
                    false
            );

            long start = System.nanoTime();

            List<Row> actual = report.collectAsList();

            double elapsedMs =
                    (System.nanoTime() - start) / 1_000_000.0;

            spark.sparkContext().clearJobGroup();

            System.out.println("FINAL PHYSICAL PLAN");
            report.explain("formatted");

            Path historyCsvDirectory =
                    outputDirectory.resolve("history-csv");

            Path lockersCsvDirectory =
                    outputDirectory.resolve("lockers-csv");

            history.select(
                            "parcel_id", "locker_id", "size",
                            "dropped", "picked", "sender_id")
                    .coalesce(1)
                    .write()
                    .mode("overwrite")
                    .option("header", "true")
                    .csv(historyCsvDirectory.toString());

            lockers.select("locker_id", "address", "tz")
                    .coalesce(1)
                    .write()
                    .mode("overwrite")
                    .option("header", "true")
                    .csv(lockersCsvDirectory.toString());

            List<ReferenceReport.ReportRow> expected =
                    ReferenceReport.calculate(
                            findCsv(historyCsvDirectory),
                            findCsv(lockersCsvDirectory));

            List<ReferenceReport.ReportRow> actualRows = actual.stream()
                    .map(row -> new ReferenceReport.ReportRow(
                            row.getAs("locker_id"),
                            LocalDate.parse(
                                    row.get(row.fieldIndex("day")).toString()),
                            row.getAs("size"),
                            row.getAs("address"),
                            ((Number) row.getAs("parcel_count")).longValue(),
                            ((Number) row.getAs("picked_count")).longValue()
                    ))
                    .toList();

            if (actualRows.size() != expected.size()
                    || !new HashSet<>(actualRows)
                            .equals(new HashSet<>(expected))) {
                throw new IllegalStateException(
                        "Spark report differs from Java reference");
            }

            long parcelCount = actualRows.stream()
                    .mapToLong(ReferenceReport.ReportRow::parcelCount)
                    .sum();

            long pickedCount = actualRows.stream()
                    .mapToLong(ReferenceReport.ReportRow::pickedCount)
                    .sum();

            System.out.println("REPORT STATISTICS");
            System.out.println("Mode: " + mode);

            System.out.printf(
                    Locale.ROOT,
                    "Execution time (ms): %.2f%n",
                    elapsedMs
            );

            System.out.println("Groups: " + actualRows.size());
            System.out.println("Parcel count: " + parcelCount);
            System.out.println("Picked count: " + pickedCount);
            System.out.println("Reference comparison: PASSED");

        } finally {
            spark.stop();
        }
    }
}
