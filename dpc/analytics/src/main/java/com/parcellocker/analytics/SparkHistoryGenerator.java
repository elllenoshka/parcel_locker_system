package com.parcellocker.analytics;

import java.util.Locale;

import org.apache.hadoop.fs.Path;
import org.apache.spark.sql.Column;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;

import static org.apache.spark.sql.functions.*;

public final class SparkHistoryGenerator {

    private SparkHistoryGenerator() {}

    private static final String HOT_SENDER = "shop-hot";
    private static final int LOCKER_COUNT = 100;

    private static Column bucket(long seed, String salt, int limit) {
        return pmod(
                xxhash64(col("id"), lit(seed), lit(salt)),
                lit(limit)
        );
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                    "Usage: SparkHistoryGenerator rows seed output-directory");
        }

        long rows = Long.parseLong(args[0]);
        long seed = Long.parseLong(args[1]);

        if (rows < 100_000) {
            throw new IllegalArgumentException(
                    "At least 100000 rows are required");
        }

        String historyPath = args[2] + "/history";
        String lockersPath = args[2] + "/lockers";

        SparkSession spark = SparkSession.builder()
                .appName("C11 LR4 History Generator")
                .getOrCreate();

        try {
            spark.conf().set("spark.sql.session.timeZone", "UTC");

            Dataset<Row> lockers = spark.range(1, LOCKER_COUNT + 1)
                    .select(
                            format_string("locker-%04d", col("id"))
                                    .alias("locker_id"),
                            concat(
                                    lit("Parcel locker "),
                                    col("id").cast("string")
                            ).alias("address"),
                            lit("Europe/Kyiv").alias("tz")
                    );

            Dataset<Row> source = spark.range(rows)
                    .withColumn(
                            "drop_epoch",
                            unix_timestamp(lit("2026-11-01 00:00:00"))
                                    .plus(bucket(seed, "drop-time", 30 * 86400))
                    )
                    .withColumn(
                            "pickup_epoch",
                            col("drop_epoch")
                                    .plus(lit(3600))
                                    .plus(bucket(seed, "storage", 71 * 3600))
                    );

            Column hotSender = pmod(
                    col("id").multiply(73L)
                            .plus(Math.floorMod(seed, 100L)),
                    lit(100L)
            ).lt(35);

            String timestampFormat = "yyyy-MM-dd'T'HH:mm:ss'Z'";

            Dataset<Row> history = source.select(
                    format_string("parcel-%09d", col("id").plus(1))
                            .alias("parcel_id"),

                    format_string(
                            "locker-%04d",
                            bucket(seed, "locker", LOCKER_COUNT).plus(1)
                    ).alias("locker_id"),

                    element_at(
                            array(lit("S"), lit("M"), lit("L")),
                            bucket(seed, "size", 3).plus(1).cast("int")
                    ).alias("size"),

                    date_format(
                            expr("timestamp_seconds(drop_epoch)"),
                            timestampFormat
                    ).alias("dropped"),

                    when(
                            bucket(seed, "pickup-status", 100).lt(80),
                            date_format(
                                    expr("timestamp_seconds(pickup_epoch)"),
                                    timestampFormat
                            )
                    ).otherwise(lit(null).cast("string"))
                            .alias("picked"),

                    when(hotSender, lit(HOT_SENDER))
                            .otherwise(format_string(
                                    "sender-%04d",
                                    bucket(seed, "sender", 1000).plus(1)
                            )).alias("sender_id")
            );

            history.write().mode("errorifexists").parquet(historyPath);
            lockers.write().mode("errorifexists").parquet(lockersPath);

            Dataset<Row> savedHistory = spark.read().parquet(historyPath);

            long actualRows = savedHistory.count();
            long hotRows = savedHistory
                    .filter(col("sender_id").equalTo(HOT_SENDER))
                    .count();

            long actualLockers = spark.read()
                    .parquet(lockersPath).count();

            double hotShare = 100.0 * hotRows / actualRows;

            Path historyDir = new Path(historyPath);
            Path lockersDir = new Path(lockersPath);

            var conf = spark.sparkContext().hadoopConfiguration();

            long historyBytes = historyDir.getFileSystem(conf)
                    .getContentSummary(historyDir).getLength();

            long lockersBytes = lockersDir.getFileSystem(conf)
                    .getContentSummary(lockersDir).getLength();

            System.out.println("LR4 O4.1 dataset statistics");
            System.out.println("Seed: " + seed);
            System.out.println("History rows: " + actualRows);
            System.out.println("Locker rows: " + actualLockers);
            System.out.println("Hot sender rows: " + hotRows);

            System.out.printf(
                    Locale.ROOT, "Hot sender share: %.2f%%%n", hotShare
            );

            System.out.println("History size (bytes): " + historyBytes);
            System.out.println("Lockers size (bytes): " + lockersBytes);
            System.out.println(
                    "Total size (bytes): " + (historyBytes + lockersBytes)
            );

            if (actualRows != rows
                    || actualLockers != LOCKER_COUNT
                    || Math.abs(hotShare - 35.0) > 0.1) {
                throw new IllegalStateException(
                        "Generated dataset does not match requirements");
            }

            System.out.println("Dataset verification: PASSED");

        } finally {
            spark.stop();
        }
    }
}
