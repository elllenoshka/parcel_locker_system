#!/usr/bin/env bash

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

# Запуск тільки в окремому тестовому середовищі.
if [[ "${DPC_PICKUP_TEST_ENV:-}" != "isolated" ]]; then
    echo "An isolated test environment is required"
    exit 1
fi

mkdir -p pickup-integration-results

OUT="pickup-integration-results"
BASE_URL="http://localhost:8000"

dc() {
    docker compose \
        -f compose.yaml \
        -f dpc/compose.pickup.yaml "$@"
}

wait_for() {
    local description="$1"
    shift

    for attempt in $(seq 1 90); do
        if "$@" >/dev/null 2>&1; then
            return 0
        fi
        sleep 2
    done

    echo "Timeout: $description" >&2
    return 1
}

api_ready() {
    curl -fsS --max-time 5 "$BASE_URL/health" |
        jq -e '.status == "ok"'
}

drop_ready() {
    curl -fsS --max-time 5 \
        -H "Authorization: Bearer dev-token" \
        "$BASE_URL/v1/drop-offs/pickup-test-drop" |
        jq -e '.state == "done"'
}

send_request() {
    local event_id="$1"
    local operation_id="$2"
    local parcel_id="$3"

    local payload

    payload=$(jq -cn \
        --arg operation "$operation_id" \
        --arg parcel "$parcel_id" \
        '{
            operationId: $operation,
            parcelId: $parcel,
            operationType: "pickup_code.issue"
        }')

    printf 'event_id:%s,event_type:pickup_code.issue.requested\t%s\t%s\n' \
        "$event_id" "$parcel_id" "$payload" |

        dc exec -T kafka \
            /opt/kafka/bin/kafka-console-producer.sh \
            --bootstrap-server kafka:9092 \
            --topic parcel-events \
            --property parse.headers=true \
            --property parse.key=true
}

read_results() {
    local count="$1"
    local file="$2"

    dc exec -T kafka \
        /opt/kafka/bin/kafka-console-consumer.sh \
        --bootstrap-server kafka:9092 \
        --topic pickup-code-results \
        --from-beginning \
        --max-messages "$count" \
        --timeout-ms 60000 > "$file"

    jq -se --argjson expected "$count" \
        'length == $expected' "$file" > /dev/null
}

get_effects() {
    curl -fsS --max-time 5 --get \
        -H "Authorization: Bearer dev-token" \
        --data-urlencode "operationId=$1" \
        "$BASE_URL/effects"
}

sql() {
    dc exec -T \
        -e PGPASSWORD=dpc_local \
        postgres \
        psql -U dpc -d dpc \
        -v ON_ERROR_STOP=1 \
        -tAc "$1"
}

echo "Waiting for DPC API"

wait_for "DPC API" api_ready

echo "Creating test drop-off"

curl -fsS \
    -H "Authorization: Bearer dev-token" \
    -H "Content-Type: application/json" \
    -X POST "$BASE_URL/v1/drop-offs" \
    -d '{
        "drop_id": "pickup-test-drop",
        "parcel_id": "pickup-test-parcel",
        "locker_id": "locker-check",
        "size": "M"
    }' > "$OUT/drop-request.json"

wait_for "Completed drop-off" drop_ready

# Тест 1. Успішна видача коду.

echo "TEST 1: successful pickup code"

send_request \
    pickup-event-1 \
    pickup-operation-1 \
    pickup-test-parcel

read_results 1 "$OUT/success.jsonl"

jq -e '
    .status == "succeeded" and
    .operationId == "pickup-operation-1" and
    .parcelId == "pickup-test-parcel" and
    (.pickupCode | type == "string") and
    (.pickupCode | test("^[0-9]{6}$")) and
    (.eventId | length > 0)
' "$OUT/success.jsonl" > /dev/null

effects_before_replay=$(get_effects pickup-operation-1 | jq -ceS .)
jq -e \
    --slurpfile result "$OUT/success.jsonl" '
        type == "array" and
        length == 1 and
        .[0].operationId == "pickup-operation-1" and
        .[0].parcelId == "pickup-test-parcel" and
        .[0].status == "succeeded" and
        .[0].pickupCode == $result[0].pickupCode and
        (.[0].createdAt | type == "string" and length > 0)
    ' <<< "$effects_before_replay" > /dev/null

echo "O4.4: exactly one saved effect - PASS"
echo "TEST 1: PASS"

# Тест 2. Повторна доставка тієї самої події.

echo "TEST 2: duplicate event"

send_request \
    pickup-event-1 \
    pickup-operation-1 \
    pickup-test-parcel

read_results 2 "$OUT/duplicate.jsonl"

jq -se '
    length == 2 and
    .[0] == .[1]
' "$OUT/duplicate.jsonl" > /dev/null

effects_after_replay=$(get_effects pickup-operation-1 | jq -ceS .)
test "$effects_before_replay" = "$effects_after_replay"

echo "O4.4: same response and effect after replay - PASS"
echo "TEST 2: PASS"

# Тест 3. Нова операція для тієї самої посилки.

echo "TEST 3: same parcel, new operation"

send_request \
    pickup-event-2 \
    pickup-operation-2 \
    pickup-test-parcel

read_results 3 "$OUT/repeated-parcel.jsonl"

jq -se '
    length == 3 and
    .[2].status == "succeeded" and
    .[2].operationId == "pickup-operation-2" and
    .[0].pickupCode == .[2].pickupCode and
    .[0].eventId != .[2].eventId
' "$OUT/repeated-parcel.jsonl" > /dev/null

echo "TEST 3: PASS"

# Тест 4. Відмова для незакладеної посилки.

echo "TEST 4: parcel is not dropped"

send_request \
    pickup-event-3 \
    pickup-operation-3 \
    pickup-not-dropped

read_results 4 "$OUT/final-results.jsonl"

jq -se '
    length == 4 and
    .[3].status == "failed" and
    .[3].operationId == "pickup-operation-3" and
    .[3].parcelId == "pickup-not-dropped" and
    .[3].error.code == "PARCEL_NOT_DROPPED" and
    (.[3].pickupCode == null)
' "$OUT/final-results.jsonl" > /dev/null

get_effects pickup-operation-3 | jq -e '. == []' > /dev/null

echo "O4.4: no successful effect for a rejected operation - PASS"
echo "TEST 4: PASS"

# Тест 5. Перевірка записів у PostgreSQL.

echo "TEST 5: database consistency"

published_ready() {
    [[ "$(sql "
        SELECT count(*)
        FROM pickup_code_operations
        WHERE operation_id IN (
            'pickup-operation-1',
            'pickup-operation-2',
            'pickup-operation-3'
        )
        AND published_at IS NOT NULL;
    ")" == "3" ]]
}

wait_for "Published results" published_ready

test "$(sql "
    SELECT count(*)
    FROM pickup_codes
    WHERE parcel_id = 'pickup-test-parcel';
")" = "1"

test "$(sql "
    SELECT count(*)
    FROM pickup_codes
    WHERE parcel_id = 'pickup-not-dropped';
")" = "0"

test "$(sql "
    SELECT count(*)
    FROM pickup_code_operations;
")" = "3"

echo "TEST 5: PASS"
echo "All pickup integration tests passed"
