
#!/usr/bin/env bash

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

export LR6_UNPROTECTED=false

docker compose \
    -f dpc/compose.lr6-pause.yaml \
    -f dpc/compose.etcd.yaml \
    build coordinator-a

run_experiment() (

    mode="$1"
    out="lr6-pause-results/$mode"

    mkdir -p "$out"

    if [[ "$mode" == "unprotected" ]]; then
        export LR6_UNPROTECTED=true
    else
        export LR6_UNPROTECTED=false
    fi

    dc() {
        docker compose \
            -p "dpc-lr6-pause-$mode-$$" \
            -f dpc/compose.lr6-pause.yaml \
            -f dpc/compose.etcd.yaml "$@"
    }

    cleanup() {
        rc=$?
        trap - EXIT

        dc unpause coordinator-a 2>/dev/null || true
        dc logs --no-color > "$out/compose.log" 2>&1 || true
        dc down -v --remove-orphans || true

        exit "$rc"
    }

    trap cleanup EXIT

    get() {
        curl -fsS --max-time 3 \
            -H "Authorization: Bearer dev-token" \
            "http://127.0.0.1:$1$2"
    }

    wait_for() {
        local deadline=$((SECONDS + $1))
        local description="$2"

        shift 2

        until "$@" >/dev/null 2>&1; do
            if (( SECONDS >= deadline )); then
                echo "Timeout: $description" >&2
                return 1
            fi

            sleep 0.5
        done
    }

    registered() {
        local port="$1"
        local owner="$2"
        local minimum="$3"

        get "$port" /v1/coordinator \
            > "$out/current-role.json" \
        && jq -e \
            --arg owner "$owner" \
            --argjson minimum "$minimum" \
            '.owner == $owner and
             .generation > $minimum and
             .is_owner == true' \
            "$out/current-role.json" \
        && get "$port" /v1/history \
            > "$out/current-history.json" \
        && jq -e \
            --arg owner "$owner" \
            --argjson generation \
            "$(jq -r '.generation' "$out/current-role.json")" \
            '.items | any(
                .event_type == "registered" and
                .owner == $owner and
                .generation == $generation
            )' "$out/current-history.json"
    }

    submit() {
        local port="$1"
        local id="$2"
        local status

        status=$(curl -fsS --max-time 5 \
            -o "$out/$id-submit.json" \
            -w '%{http_code}' \
            -H "Authorization: Bearer dev-token" \
            -H "Content-Type: application/json" \
            -d "{\"drop_id\":\"$id\",\"parcel_id\":\"parcel-$id\",\"locker_id\":\"locker-lr6-pause\",\"size\":\"M\"}" \
            "http://127.0.0.1:$port/v1/drop-offs")

        test "$status" = "202"
    }

    gate_ready() {
        dc exec -T "$1" \
            test -f "/tmp/dpc-lr6-pause/$2.ready"
    }

    read_gate() {
        dc exec -T "$1" \
            cat "/tmp/dpc-lr6-pause/$2.ready"
    }

    release_gate() {
        dc exec -T "$1" \
            touch "/tmp/dpc-lr6-pause/$2.release"
    }

    has_state() {
        get 18003 "/v1/drop-offs/$1" \
            > "$out/$1.json" \
        && jq -e --arg expected "$2" \
            '.state == $expected' \
            "$out/$1.json"
    }

    echo "=== Experiment: $mode ==="

    dc config --quiet

    # Спочатку запускаємо A, щоб він став власником ролі.
    dc up -d --no-build postgres etcd coordinator-a

    wait_for 180 "Initial coordinator A" \
        registered 18000 coordinator-a 0

    cp "$out/current-role.json" "$out/before-pause.json"

    old_generation=$(jq -r '.generation' \
        "$out/before-pause.json")

    # Запускаємо резервний координатор B.
    dc up -d --no-build coordinator-b

    wait_for 180 "Coordinator B API" \
        get 18003 /v1/coordinator

    # Окремий ресурс: лише одна вільна комірка.
    dc exec -T postgres psql \
        -U dpc -d dpc \
        -v ON_ERROR_STOP=1 \
        -c "INSERT INTO locker_cells
            (locker_id, size, total, used)
            VALUES ('locker-lr6-pause', 'M', 1, 0);"

    # A отримує покоління та зупиняється перед транзакцією.
    submit 18000 lr6-pause-old

    wait_for 30 "Old coordinator permit" \
        gate_ready coordinator-a old-permit

    read_gate coordinator-a old-permit \
        > "$out/old-permit.txt"

    test "$(cat "$out/old-permit.txt")" = \
        "coordinator-a $old_generation"

    # Призупиняємо весь контейнер довше за TTL.
    dc pause coordinator-a

    pause_started=$(date +%s%3N)

    sleep 6

    # B повинен отримати і зареєструвати нове покоління.
    wait_for 40 "Coordinator B takeover" \
        registered 18003 coordinator-b "$old_generation"

    cp "$out/current-role.json" "$out/after-transfer.json"

    new_generation=$(jq -r '.generation' \
        "$out/after-transfer.json")

    dc unpause coordinator-a

    pause_finished=$(date +%s%3N)

    pause_duration=$((pause_finished - pause_started))

    test "$pause_duration" -gt 5000

    # Новий власник читає стан ресурсу.
    submit 18003 lr6-pause-new

    wait_for 30 "New coordinator reads resource" \
        gate_ready coordinator-b new-read

    read_gate coordinator-b new-read \
        > "$out/new-read.txt"

    test "$(cat "$out/new-read.txt")" = "0 1"

    if [[ "$mode" == "unprotected" ]]; then

        # Без захисту старий власник також читає
        # початковий стан того самого ресурсу.
        release_gate coordinator-a old-permit

        wait_for 30 "Old coordinator reads resource" \
            gate_ready coordinator-a old-read

        read_gate coordinator-a old-read \
            > "$out/old-read.txt"

        test "$(cat "$out/old-read.txt")" = "0 1"

        release_gate coordinator-b new-read

        wait_for 30 "New operation completed" \
            has_state lr6-pause-new done

        release_gate coordinator-a old-read

        wait_for 30 "Stale operation accepted" \
            has_state lr6-pause-old done

        expected_event="accepted"
        expected_done=2
        expected_invariant=false
        expected_stale=1

    else

        # Із захистом новий власник завершує операцію,
        # а старе покоління відхиляється.
        release_gate coordinator-b new-read

        wait_for 30 "New operation completed" \
            has_state lr6-pause-new done

        release_gate coordinator-a old-permit

        wait_for 30 "Stale operation rejected" \
            has_state lr6-pause-old rejected

        jq -e '.reason == "invalid coordinator generation"' \
            "$out/lr6-pause-old.json"

        expected_event="rejected"
        expected_done=1
        expected_invariant=true
        expected_stale=0

    fi

    # Отримуємо стан ресурсу та історію через API.
    get 18003 /v1/locker-cells/locker-lr6-pause \
        > "$out/resource.json"

    get 18003 /v1/history \
        > "$out/history.json"

    # Перевіряємо інваріант ресурсу.
    jq -e \
        --argjson done "$expected_done" \
        --argjson invariant "$expected_invariant" \
        '.invariant_ok == $invariant and
         (.cells | length == 1) and
         (.cells[0] |
            .size == "M" and
            .total == 1 and
            .used == 1 and
            .done == $done)' \
        "$out/resource.json"

    # Перевіряємо історію поколінь та операцій.
    jq -e \
        --argjson old "$old_generation" \
        --argjson new "$new_generation" \
        --arg event "$expected_event" \
        --argjson stale "$expected_stale" '
        .items as $h |

        ($h | map(select(
            .event_type == "registered" and
            .owner == "coordinator-b" and
            .generation == $new
        ))) as $registration |

        ($h | map(select(
            .drop_id == "lr6-pause-old" and
            .owner == "coordinator-a" and
            .generation == $old and
            .registered_generation == $new and
            .event_type == $event
        ))) as $old_operation |

        ($h | map(select(
            .drop_id == "lr6-pause-new" and
            .owner == "coordinator-b" and
            .generation == $new and
            .registered_generation == $new and
            .event_type == "accepted"
        ))) as $new_operation |

        ($registration | length) == 1 and
        ($old_operation | length) == 1 and
        ($new_operation | length) == 1 and
        $old_operation[0].id > $registration[0].id and
        $new_operation[0].id > $registration[0].id and

        ($h | map(select(
            .event_type == "accepted" and
            .generation != .registered_generation
        )) | length) == $stale
        ' "$out/history.json"

    {
        echo "Mode: $mode"
        echo "Old generation: $old_generation"
        echo "New generation: $new_generation"
        echo "Pause duration: $pause_duration ms"
        echo "Old operation: $expected_event"
        echo "Completed operations: $expected_done"
        echo "Accepted stale operations: $expected_stale"
        echo "Resource invariant: $expected_invariant"
        echo "All checks passed"
    } | tee "$out/summary.txt"

)

run_experiment protected
run_experiment unprotected

echo "DPC LR6 O6.3: both experiments passed"
