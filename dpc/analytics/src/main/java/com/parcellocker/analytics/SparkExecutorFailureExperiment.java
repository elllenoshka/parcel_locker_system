package com.parcellocker.analytics;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import org.apache.spark.SparkEnv;
import org.apache.spark.TaskContext;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.api.java.UDF2;
import org.apache.spark.sql.types.DataTypes;

import static org.apache.spark.sql.functions.callUDF;
import static org.apache.spark.sql.functions.col;

public final class SparkExecutorFailureExperiment {

    private SparkExecutorFailureExperiment() {}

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
        if (args.length != 4
                || !args[3].equals("--inject-executor-failure")) {
            throw new IllegalArgumentException(
                    "Usage: SparkExecutorFailureExperiment "
                            + "history-parquet lockers-parquet output-directory "
                            + "--inject-executor-failure");
        }

        Path outputDirectory = Path.of(args[2]);
        Files.createDirectories(outputDirectory);

        String failureMarker = outputDirectory
                .resolve("executor-failure.txt")
                .toString();

        if (Files.exists(Path.of(failureMarker))) {
            throw new IllegalStateException(
                    "Failure marker already exists");
        }

        SparkSession spark = SparkSession.builder()
                .appName("C11 LR4 Executor Failure Experiment")
                .getOrCreate();

        try {
            if (!spark.sparkContext().master().startsWith("spark://")) {
                throw new IllegalStateException(
                        "A standalone Spark test cluster is required");
            }

            spark.conf().set("spark.sql.session.timeZone", "UTC");
            spark.conf().set("spark.sql.shuffle.partitions", "8");
            spark.conf().set("spark.sql.autoBroadcastJoinThreshold", "-1");
            spark.conf().set(
                    "spark.sql.adaptive.autoBroadcastJoinThreshold", "-1");

            Dataset<Row> history = spark.read().parquet(args[0]);
            Dataset<Row> lockers = spark.read().parquet(args[1]);

            spark.udf().register(
                    "fail_executor_once",
                    (UDF2<String, String, String>) (parcelId, lockerId) -> {

                        if (!"parcel-000000001".equals(parcelId)) {
                            return lockerId;
                        }

                        TaskContext task = TaskContext.get();
                        String executorId = SparkEnv.get().executorId();

                        if (task == null || "driver".equals(executorId)) {
                            throw new IllegalStateException(
                                    "Failure must occur inside an executor");
                        }

                        String evidence =
                                "executor=" + executorId + "\n"
                                + "stage=" + task.stageId() + "\n"
                                + "partition=" + task.partitionId() + "\n"
                                + "attempt=" + task.attemptNumber() + "\n"
                                + "taskAttemptId=" + task.taskAttemptId() + "\n"
                                + "parcel=" + parcelId + "\n";

                        try {
                            Files.writeString(
                                    Path.of(failureMarker),
                                    evidence,
                                    StandardOpenOption.CREATE_NEW,
                                    StandardOpenOption.WRITE
                            );
                        } catch (FileAlreadyExistsException alreadyFailed) {
                            return lockerId;
                        }

                        System.err.println(
                                "Injecting controlled executor failure: "
                                        + executorId);

                        Runtime.getRuntime().halt(17);

                        return lockerId;
                    },
                    DataTypes.StringType
            );

            Dataset<Row> faultInput = history.withColumn(
                    "locker_id",
                    callUDF(
                            "fail_executor_once",
                            col("parcel_id"),
                            col("locker_id")
                    )
            );

            Dataset<Row> report = SparkBatchReport.build(
                    faultInput, lockers);

            spark.sparkContext().setJobGroup(
                    "lr4-failure-report",
                    "Report with controlled executor failure",
                    false
            );

            long start = System.nanoTime();

            List<Row> actual = report.collectAsList();

            double elapsedMs =
                    (System.nanoTime() - start) / 1_000_000.0;

            spark.sparkContext().clearJobGroup();

            if (!Files.exists(Path.of(failureMarker))) {
                throw new IllegalStateException(
                        "Executor failure was not triggered");
            }

            System.out.println("EXECUTOR FAILURE EVIDENCE");
            System.out.println(Files.readString(Path.of(failureMarker)));

            Path historyCsv = outputDirectory.resolve("history-csv");
            Path lockersCsv = outputDirectory.resolve("lockers-csv");

            history.select(
                            "parcel_id", "locker_id", "size",
                            "dropped", "picked", "sender_id")
                    .coalesce(1)
                    .write()
                    .mode("overwrite")
                    .option("header", "true")
                    .csv(historyCsv.toString());

            lockers.select("locker_id", "address", "tz")
                    .coalesce(1)
                    .write()
                    .mode("overwrite")
                    .option("header", "true")
                    .csv(lockersCsv.toString());

            List<ReferenceReport.ReportRow> expected =
                    ReferenceReport.calculate(
                            findCsv(historyCsv),
                            findCsv(lockersCsv)
                    );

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
                        "Recovered report differs from Java reference");
            }

            long parcels = actualRows.stream()
                    .mapToLong(ReferenceReport.ReportRow::parcelCount)
                    .sum();

            long picked = actualRows.stream()
                    .mapToLong(ReferenceReport.ReportRow::pickedCount)
                    .sum();

            System.out.println("RECOVERY STATISTICS");

            System.out.printf(
                    Locale.ROOT,
                    "Execution time (ms): %.2f%n",
                    elapsedMs
            );

            System.out.println("Groups: " + actualRows.size());
            System.out.println("Parcel count: " + parcels);
            System.out.println("Picked count: " + picked);
            System.out.println("Executor failure: TRIGGERED");
            System.out.println("Report recovery: PASSED");
            System.out.println("Reference comparison: PASSED");

        } finally {
            spark.stop();
        }
    }
}
