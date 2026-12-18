package com.parcellocker.analytics;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import org.apache.spark.api.java.function.VoidFunction2;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;
import org.apache.spark.sql.streaming.StreamingQuery;
import org.apache.spark.sql.streaming.StreamingQueryProgress;
import org.apache.spark.sql.streaming.Trigger;
import org.apache.spark.sql.types.StructType;

import static org.apache.spark.sql.functions.*;

public final class LockerStreaming {

    public static void main(String[] args) throws Exception {
        if (args.length < 4 || args.length > 6) {
            throw new IllegalArgumentException(
                    "Usage: LockerStreaming kafka checkpoint output mode [watermark] [topic]");
        }

        String bootstrapServers = args[0];
        String checkpoint = args[1];
        String output = args[2];

        String watermarkDelay = args.length >= 5
                ? args[4]
                : "10 minutes";

        String topic = args.length >= 6
                ? args[5]
                : "locker-events";

        SparkSession spark = SparkSession.builder()
                .appName("Locker Streaming")
                .getOrCreate();

        spark.conf().set("spark.sql.session.timeZone", "UTC");
        spark.conf().set("spark.sql.shuffle.partitions", "4");

        System.out.println("DPC_STREAMING_TOPIC " + topic);
        System.out.println("DPC_STREAMING_WATERMARK " + watermarkDelay);

        StructType schema = new StructType()
                .add("event_id", "string")
                .add("parcel_id", "string")
                .add("locker_id", "string")
                .add("size", "string")
                .add("kind", "string")
                .add("event_time", "string");

        try {
            Dataset<Row> events = spark.readStream()
                    .format("kafka")
                    .option("kafka.bootstrap.servers", bootstrapServers)
                    .option("subscribe", topic)
                    .option("startingOffsets", "earliest")
                    .option("maxOffsetsPerTrigger", "6")
                    .load()
                    .select(from_json(
                            col("value").cast("string"), schema)
                            .alias("event"))
                    .select("event.*")
                    .withColumn("event_time",
                            to_timestamp(col("event_time")))
                    .filter(col("event_time").isNotNull()
                            .and(col("event_id").isNotNull())
                            .and(length(trim(col("event_id"))).gt(0))
                            .and(col("locker_id").isNotNull())
                            .and(col("kind").isin("drop", "pickup")));

            // О5.1 — усунення дублікатів подій у межах watermark.
            Dataset<Row> uniqueEvents = events
                    .withWatermark("event_time", watermarkDelay)
                    .dropDuplicatesWithinWatermark("event_id");

            // О5.2 — агрегування за часом події.
            Dataset<Row> result = uniqueEvents
                    .groupBy(
                            window(col("event_time"), "1 hour"),
                            col("locker_id"))
                    .agg(
                            sum(when(col("kind").equalTo("drop"), 1L)
                                    .otherwise(0L)).alias("drop_count"),
                            sum(when(col("kind").equalTo("pickup"), 1L)
                                    .otherwise(0L)).alias("pickup_count"))
                    .select(
                            col("locker_id"),
                            date_format(col("window.start"),
                                    "yyyy-MM-dd'T'HH:mm:ss'Z'")
                                    .alias("window_start"),
                            date_format(col("window.end"),
                                    "yyyy-MM-dd'T'HH:mm:ss'Z'")
                                    .alias("window_end"),
                            col("drop_count"),
                            col("pickup_count"));

            Trigger trigger = args[3].equals("available")
                    ? Trigger.AvailableNow()
                    : Trigger.ProcessingTime("5 seconds");

            StreamingQuery query = result.writeStream()
                    .outputMode("append")
                    .option("checkpointLocation", checkpoint)
                    .trigger(trigger)
                    .foreachBatch(
                            (VoidFunction2<Dataset<Row>, Long>)
                                    (batch, batchId) ->
                                            saveBatch(batch, batchId, output))
                    .start();

            query.awaitTermination();

            // О5.1 та О5.3 — метрики дублікатів, запізнення
            // і тривалості оброблення мікропакетів.
            for (StreamingQueryProgress progress
                    : query.recentProgress()) {

                System.out.println(
                        "DPC_STREAMING_PROGRESS " + progress.json());
            }

        } finally {
            spark.stop();
        }
    }

    private static void saveBatch(
            Dataset<Row> batch, long batchId, String output)
            throws Exception {

        Path directory = Path.of(output);
        Files.createDirectories(directory);

        Dataset<Row> rows = batch.select(
                col("locker_id"),
                col("window_start"),
                to_json(struct(
                        col("locker_id"),
                        col("window_start"),
                        col("window_end"),
                        col("drop_count"),
                        col("pickup_count")
                )).alias("payload"));

        List<Row> records = rows.collectAsList();

        for (Row row : records) {
            String key = row.getString(0) + "|" + row.getString(1);

            String fileName = Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(key.getBytes(StandardCharsets.UTF_8));

            Path target = directory.resolve(fileName + ".json");
            Path temporary = Files.createTempFile(
                    directory, "panel-", ".tmp");

            try {
                Files.writeString(temporary, row.getString(2),
                        StandardCharsets.UTF_8);

                Files.move(temporary, target,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temporary);
            }
        }

        if (!records.isEmpty()) {
            System.out.println("Panel batch " + batchId + " written");

            System.out.println(
                    "DPC_PANEL_FINALIZED batch=" + batchId
                            + " rows=" + records.size()
                            + " time=" + Instant.now());

            // О5.4 — імітація аварії після запису результату.
            String crashMarker =
                    System.getenv("DPC_TEST_CRASH_AFTER_WRITE");

            if (crashMarker != null && !crashMarker.isBlank()) {
                Path marker = Path.of(crashMarker);

                if (!Files.exists(marker)) {
                    Files.writeString(marker, Long.toString(batchId));
                    System.out.println("Forced failure after batch " + batchId);
                    System.out.flush();
                    Runtime.getRuntime().halt(99);
                }
            }
        }
    }
}
