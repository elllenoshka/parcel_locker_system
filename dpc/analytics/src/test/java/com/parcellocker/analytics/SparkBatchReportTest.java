
package com.parcellocker.analytics;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.apache.spark.sql.SparkSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.apache.spark.sql.functions.col;
import static org.apache.spark.sql.functions.sum;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SparkBatchReportTest {

    @Test
    void sparkGroupsMatchReferenceExactly(@TempDir Path temp) throws Exception {
        SparkSession spark = SparkSession.builder()
                .master("local[2]")
                .appName("C11 LR4 report test")
                .config("spark.ui.enabled", "false")
                .config("spark.sql.session.timeZone", "UTC")
                .config("spark.driver.host", "127.0.0.1")
                .getOrCreate();

        try {
            Path fixtures = Path.of("fixtures");

            var history = spark.read()
                    .option("header", "true")
                    .option("inferSchema", "false")
                    .option("nullValue", "")
                    .csv(fixtures.resolve("history.csv").toString());

            var lockers = spark.read()
                    .option("header", "true")
                    .option("inferSchema", "false")
                    .csv(fixtures.resolve("lockers.csv").toString());

            Path historyParquet = temp.resolve("history-parquet");
            Path lockersParquet = temp.resolve("lockers-parquet");

            history.write().parquet(historyParquet.toString());
            lockers.write().parquet(lockersParquet.toString());

            var report = SparkBatchReport.build(
                    spark.read().parquet(historyParquet.toString()),
                    spark.read().parquet(lockersParquet.toString()));

            var actual = report.withColumn("day", col("day").cast("string"))
                    .collectAsList();

            Map<String, ReferenceReport.ReportRow> expected =
                    ReferenceReport.calculate(
                            fixtures.resolve("history.csv"),
                            fixtures.resolve("lockers.csv"))
                    .stream()
                    .collect(Collectors.toMap(
                            row -> row.lockerId() + ":" + row.day() + ":" + row.size(),
                            Function.identity()));

            assertEquals(expected.size(), actual.size());

            for (var row : actual) {
                String key = row.getAs("locker_id") + ":"
                        + row.getAs("day") + ":" + row.getAs("size");

                var reference = expected.get(key);

                assertEquals(reference.day(),
                        LocalDate.parse(row.getAs("day").toString()));
                assertEquals(reference.address(), row.getAs("address"));
                assertEquals(reference.parcelCount(),
                        ((Number) row.getAs("parcel_count")).longValue());
                assertEquals(reference.pickedCount(),
                        ((Number) row.getAs("picked_count")).longValue());
            }

            // Перевірка збереження звіту у двох форматах
            Path output = temp.resolve("result");
            SparkBatchReport.writeOutputs(report, output.toString());

            var savedParquet = spark.read().parquet(output.toString());
            var savedJson = spark.read().json(output + "-json");

            assertEquals(7, savedParquet.count());
            assertEquals(7, savedJson.count());

            var totals = savedJson
                    .agg(sum("parcel_count"), sum("picked_count"))
                    .first();

            assertEquals(8L, ((Number) totals.get(0)).longValue());
            assertEquals(6L, ((Number) totals.get(1)).longValue());

        } finally {
            spark.stop();
        }
    }
}
