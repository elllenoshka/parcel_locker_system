import sys
from pyspark.sql import SparkSession


def main() -> None:
    input_path = sys.argv[1] if len(sys.argv) > 1 else "/opt/spark/RELEASE"
    partitions = int(sys.argv[2]) if len(sys.argv) > 2 else 4

    spark = (
        SparkSession.builder.appName("ParcelLockerAnalytics")
        .getOrCreate()
    )
    sc = spark.sparkContext

    # Синтетические события посылок + чтение входного файла как проверка доступа к /data или /opt/spark
    sample_events = [
        ("locker_created", 1),
        ("parcel_deposited", 1),
        ("parcel_deposited", 1),
        ("courier_assigned", 1),
        ("parcel_picked_up", 1),
        ("parcel_deposited", 1),
        ("parcel_expired", 1),
    ]

    events_rdd = sc.parallelize(sample_events, numSlices=partitions)
    counts = (
        events_rdd.reduceByKey(lambda a, b: a + b)
        .sortBy(lambda item: item[1], ascending=False)
        .collect()
    )

    lines_count = sc.textFile(input_path).count()

    print("=== Parcel Locker Spark Summary ===")
    print(f"Input file: {input_path} (lines={lines_count})")
    for event_name, total in counts:
        print(f"  {event_name}: {total}")

    spark.stop()


if __name__ == "__main__":
    main()