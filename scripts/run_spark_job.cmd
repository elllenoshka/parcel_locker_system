@echo off
setlocal

set MASTER_CONTAINER=parcel_locker_system-spark-master-1
set SPARK_MASTER_URL=spark://spark-master:7077
set JOB_PATH=%~1
if "%JOB_PATH%"=="" set JOB_PATH=/opt/spark/jobs/parcel_analytics.py
set INPUT_PATH=%~2
if "%INPUT_PATH%"=="" set INPUT_PATH=/opt/spark/RELEASE

docker exec %MASTER_CONTAINER% /opt/spark/bin/spark-submit --master %SPARK_MASTER_URL% %JOB_PATH% %INPUT_PATH%