import json
import os
import subprocess
import sys
import time

from concurrent.futures import ThreadPoolExecutor
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "locker-sync-results"

BASE_URL = "http://localhost:8000"
TOKEN = "dev-token"

LOCKER = "locker-sync-test"


# Тестовий HTTP-сервер, який імітує Web Backend.
class MockWeb(BaseHTTPRequestHandler):

    def do_GET(self):

        if self.path != "/v1/internal/lockers/snapshot":
            self.send_error(404)
            return

        expected = "Bearer " + os.environ["WEB_INTERNAL_TOKEN"]

        if self.headers.get("Authorization") != expected:
            self.send_error(401)
            return

        snapshot = Path("/data/snapshot.json")

        if not snapshot.exists():
            self.send_error(503)
            return

        body = snapshot.read_bytes()

        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def mock_server():
    ThreadingHTTPServer(
        ("0.0.0.0", 8080),
        MockWeb
    ).serve_forever()


def compose(*args):

    return subprocess.check_output(
        [
            "docker", "compose",
            "-f", "compose.yaml",
            "-f", "dpc/compose.locker-sync-test.yaml",
            *args
        ],
        cwd=ROOT,
        text=True
    ).strip()


def sql(query):

    return compose(
        "exec", "-T",
        "-e", "PGPASSWORD=dpc_local",
        "postgres",
        "psql", "-U", "dpc", "-d", "dpc",
        "-v", "ON_ERROR_STOP=1",
        "-tAc", query
    )


def api(path, payload=None):

    headers = {
        "Authorization": "Bearer " + TOKEN
    }

    data = None

    if payload is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(payload).encode()

    request = Request(
        BASE_URL + path,
        data=data,
        headers=headers
    )

    try:
        response = urlopen(request, timeout=5)

    except HTTPError as error:
        response = error

    with response:

        body = response.read().decode()

        try:
            result = json.loads(body)

        except ValueError:
            result = body

        return response.status, result


def wait_for(description, condition):

    deadline = time.monotonic() + 180

    while time.monotonic() < deadline:

        try:
            if condition():
                return

        except (URLError, TimeoutError, OSError):
            pass

        time.sleep(2)

    raise RuntimeError("Timeout: " + description)


def ready():

    return api("/v1/locker-sync") == (
        200,
        {"enabled": True, "ready": True}
    )


def pending():

    return api("/v1/locker-sync") == (
        200,
        {"enabled": True, "ready": False}
    )


def drop(drop_id, locker=LOCKER, size="S"):

    return api("/v1/drop-offs", {
        "drop_id": drop_id,
        "parcel_id": "parcel-" + drop_id,
        "locker_id": locker,
        "size": size
    })


def state(drop_id):

    status, result = api(
        "/v1/drop-offs/" + drop_id
    )

    if status != 200:
        return None

    return result["state"]


def snapshot(used=1):

    return {
        "lockers": [
            {
                "locker_id": LOCKER,
                "cells": [
                    {
                        "size": "S",
                        "total": 3,
                        "used": used
                    },
                    {
                        "size": "M",
                        "total": 1,
                        "used": 0
                    }
                ]
            }
        ]
    }


def publish_snapshot(data):

    temporary = OUT / "snapshot.tmp"

    temporary.write_text(
        json.dumps(data),
        encoding="utf-8"
    )

    temporary.replace(OUT / "snapshot.json")


def managed_count():

    return sql("""
        SELECT count(*)
        FROM locker_cells
        WHERE web_managed = true;
    """)


def logs_contain(message):

    return message in compose(
        "logs", "--no-color", "dpc"
    )


def check():

    if os.environ.get(
        "DPC_LOCKER_SYNC_TEST_ENV"
    ) != "isolated":

        raise RuntimeError(
            "An isolated test environment is required"
        )

    OUT.mkdir(exist_ok=True)

    # 1. Web недоступний: закладання заборонено.
    wait_for("pending synchronization", pending)

    assert drop("before-sync")[0] == 503
    assert managed_count() == "0"

    print("TEST 1: unavailable Web - PASS", flush=True)

    # 2. Некоректні лічильники відхиляються.
    publish_snapshot(snapshot(used=4))

    wait_for(
        "invalid counters",
        lambda: logs_contain("Invalid cell counters")
    )

    assert pending()
    assert managed_count() == "0"

    print("TEST 2: invalid counters - PASS", flush=True)

    # 3. Дублікати ресурсів відхиляються.
    invalid = snapshot()

    invalid["lockers"][0]["cells"].append(
        {"size": "S", "total": 3, "used": 1}
    )

    publish_snapshot(invalid)

    wait_for(
        "duplicate resources",
        lambda: logs_contain("Duplicate cell size")
    )

    assert managed_count() == "0"
    assert pending()

    print("TEST 3: duplicate resources - PASS", flush=True)

    # 4. Конфлікт із тестовим ресурсом та відкат.
    sql("""
        INSERT INTO locker_cells (locker_id, size, total, used, web_managed)
        VALUES ('locker-check', 'M', 100000, 0, false)
        ON CONFLICT (locker_id, size) DO NOTHING
    """)

    conflict = snapshot()

    conflict["lockers"].append({
        "locker_id": "locker-check",
        "cells": [
            {"size": "M", "total": 5, "used": 0}
        ]
    })

    publish_snapshot(conflict)

    wait_for(
        "resource conflict",
        lambda: logs_contain(
            "Resource conflict for locker locker-check"
        )
    )

    assert managed_count() == "0"

    print("TEST 4: transaction rollback - PASS", flush=True)

    # 5. Успішна синхронізація.
    publish_snapshot(snapshot())

    wait_for("successful synchronization", ready)

    assert managed_count() == "2"

    status, result = api(
        "/v1/locker-cells/" + LOCKER
    )

    assert status == 200
    assert result["invariant_ok"] is True

    cells = {
        cell["size"]: cell
        for cell in result["cells"]
    }

    assert cells["S"]["total"] == 3
    assert cells["S"]["used"] == 1
    assert cells["S"]["free"] == 2

    assert drop(
        "test-resource",
        locker="locker-check",
        size="M"
    )[0] == 404

    assert drop(
        "unknown-size",
        size="L"
    )[0] == 404

    print("TEST 5: successful synchronization - PASS", flush=True)

    # 6. Повторна синхронізація після перезапуску.
    compose("restart", "dpc")

    wait_for("repeated synchronization", ready)

    assert managed_count() == "2"

    print("TEST 6: repeated synchronization - PASS", flush=True)

    # 7. Конкурентні закладання.
    ids = [
        f"sync-drop-{i}"
        for i in range(1, 7)
    ]

    with ThreadPoolExecutor(max_workers=6) as pool:

        responses = list(pool.map(drop, ids))

    assert all(
        status == 202
        for status, _ in responses
    )

    wait_for(
        "completed drop-offs",
        lambda: all(
            state(drop_id) in {
                "done", "rejected", "failed"
            }
            for drop_id in ids
        )
    )

    states = [
        state(drop_id)
        for drop_id in ids
    ]

    assert states.count("done") == 2
    assert states.count("rejected") == 4
    assert states.count("failed") == 0

    status, result = api(
        "/v1/locker-cells/" + LOCKER
    )

    assert status == 200
    assert result["invariant_ok"] is True

    cells = {
        cell["size"]: cell
        for cell in result["cells"]
    }

    assert cells["S"]["used"] == 3
    assert cells["S"]["total"] == 3
    assert cells["S"]["free"] == 0

    (OUT / "final-cells.json").write_text(
        json.dumps(result, indent=2),
        encoding="utf-8"
    )

    print("TEST 7: concurrent drop-offs - PASS", flush=True)

    # 8. Застарілий snapshot не перезаписує ресурс.
    compose("restart", "dpc")

    wait_for(
        "stale snapshot rejection",
        lambda: pending() and logs_contain(
            "Web and DPC resource states do not match"
        )
    )

    assert drop("stale-snapshot")[0] == 503

    assert sql("""
        SELECT used
        FROM locker_cells
        WHERE locker_id = 'locker-sync-test'
        AND size = 'S';
    """) == "3"

    publish_snapshot(snapshot(used=3))

    wait_for("recovery after synchronization", ready)

    assert managed_count() == "2"

    print("TEST 8: stale snapshot protection - PASS", flush=True)

    print(
        "All locker synchronization tests passed",
        flush=True
    )


if __name__ == "__main__":

    if len(sys.argv) > 1 and sys.argv[1] == "mock":
        mock_server()

    else:
        check()
