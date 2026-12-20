import json
import os
import re
import subprocess
import time

from http.cookiejar import CookieJar
from urllib.request import (
    Request,
    build_opener,
    HTTPCookieProcessor,
)
from urllib.error import HTTPError


WEB = "http://localhost:8001"
DPC = "http://localhost:8000"

PROJECT = "web-dpc-e2e-ci"

web = build_opener(HTTPCookieProcessor(CookieJar()))
dpc = build_opener()


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def request(
    opener,
    base,
    path,
    method="GET",
    body=None,
    headers=None,
    expected=200,
):
    request_headers = {
        "Accept": "application/json",
    }

    request_headers.update(headers or {})

    data = None

    if body is not None:
        data = json.dumps(body).encode("utf-8")
        request_headers["Content-Type"] = "application/json"

    req = Request(
        base + path,
        data=data,
        headers=request_headers,
        method=method,
    )

    try:
        with opener.open(req, timeout=10) as response:
            require(
                response.status == expected,
                f"Unexpected HTTP status for {path}: "
                f"{response.status}",
            )

            raw = response.read()

            return json.loads(raw) if raw else {}

    except HTTPError as error:
        raise RuntimeError(
            f"{method} {path}: HTTP {error.code}"
        ) from error


def web_request(path, **kwargs):
    headers = kwargs.pop("headers", {}) or {}

    if kwargs.get("method", "GET") in {
        "POST", "PUT", "PATCH", "DELETE"
    }:
        headers = {
            "Origin": "http://localhost:63342",
            "Sec-Fetch-Site": "same-site",
            **headers,
        }

    return request(
        web,
        WEB,
        path,
        headers=headers,
        **kwargs,
    )


def dpc_request(path, **kwargs):
    return request(
        dpc,
        DPC,
        path,
        headers={"Authorization": "Bearer dev-token"},
        **kwargs,
    )


def wait_for(description, action, timeout=150):
    deadline = time.monotonic() + timeout
    last_error = None

    while time.monotonic() < deadline:
        try:
            result = action()

            if result:
                return result

        except Exception as error:
            last_error = str(error)

        time.sleep(2)

    raise RuntimeError(
        f"Timeout: {description}. "
        f"Last error: {last_error}"
    )


def compose(*args):
    return subprocess.run(
        [
            "docker", "compose",
            "-p", PROJECT,
            "-f", "compose.yaml",
            "-f", ".web-dpc-e2e.compose.yaml",
            *args,
        ],
        check=True,
        capture_output=True,
        text=True,
        timeout=60,
    ).stdout.strip()


def sql(database, statement):
    username = "app" if database == "app" else "dpc"
    password = "app" if database == "app" else "dpc_local"

    return compose(
        "exec", "-T",
        "-e", f"PGPASSWORD={password}",
        "postgres",
        "psql",
        "-U", username,
        "-d", database,
        "-v", "ON_ERROR_STOP=1",
        "-qAt",
        "-c", statement,
    )


def kafka_group_ready(group):
    output = compose(
        "exec", "-T", "kafka",
        "/opt/kafka/bin/kafka-consumer-groups.sh",
        "--bootstrap-server", "kafka:9092",
        "--describe",
        "--group", group,
        "--state",
    )

    return "Stable" in output


def prepare_test_data():
    sql("app", """
        BEGIN;

        UPDATE cell
        SET status = 'occupied'
        WHERE id IN ('c02-01', 'c02-02');

        INSERT INTO parcel (
            id,
            sender_id,
            recipient_phone,
            weight_g,
            size,
            cell_id,
            status,
            expires_at
        )
        VALUES
        (
            'e2e-pickup-ok',
            'u-user-2',
            '+380512345678',
            500,
            'M',
            'c02-01',
            'dropped',
            now() + interval '1 day'
        ),
        (
            'e2e-pickup-missing',
            'u-user-2',
            '+380512345678',
            500,
            'M',
            'c02-02',
            'dropped',
            now() + interval '1 day'
        );

        COMMIT;
    """)

    sql("dpc", """
        INSERT INTO locker_cells (
            locker_id, size, total, used
        )
        VALUES ('locker-0002', 'M', 5, 0);
    """)

    print("PASS: isolated test data prepared")


def terminal_drop_off():
    result = dpc_request(
        "/v1/drop-offs/e2e-drop-ok"
    )

    if result["state"] in {
        "done", "rejected", "failed"
    }:
        return result

    return None


def create_pickup(parcel_id, key):
    return web_request(
        f"/v1/parcels/{parcel_id}/pickup-codes",
        method="POST",
        headers={"Idempotency-Key": key},
        expected=202,
    )


def terminal_operation(operation_id):
    result = web_request(
        f"/v1/operations/{operation_id}"
    )

    if result["status"] in {
        "succeeded", "failed"
    }:
        return result

    return None


def wait_operation(operation_id):
    return wait_for(
        f"operation {operation_id}",
        lambda: terminal_operation(operation_id),
    )


def parse_result(operation):
    result = operation.get("result")

    return (
        json.loads(result)
        if isinstance(result, str)
        else result
    )


def notification_items(after):
    result = web_request(
        f"/v1/me/notifications?after={after}&limit=50"
    )

    return result["items"]


def main():
    require(
        os.environ.get("GITHUB_ACTIONS") == "true"
        and os.environ.get("WEB_DPC_E2E_TEST_ENV")
        == "isolated"
        and os.environ.get("COMPOSE_PROJECT_NAME")
        == PROJECT,
        "This test must run only in isolated GitHub Actions",
    )

    wait_for(
        "Web Backend",
        lambda: web_request("/health").get("status") == "UP",
    )

    wait_for(
        "DPC Backend",
        lambda: dpc_request("/health").get("status") == "ok",
    )

    wait_for(
        "Web Kafka consumer",
        lambda: kafka_group_ready(
            "pickup-code-results-web"
        ),
    )

    wait_for(
        "DPC Kafka consumer",
        lambda: kafka_group_ready("dpc-pickup-code"),
    )

    print("PASS: Web, DPC and Kafka are ready")

    prepare_test_data()

    user = web_request(
        "/v1/auth/login",
        method="POST",
        body={
            "login": "user1",
            "password": "user-pass",
        },
    )

    require(
        user["id"] == "u-user-1",
        "Unexpected authenticated user",
    )

    print("PASS: Web authentication")

    before = web_request(
        "/v1/me/notifications/head"
    )["position"]

    dpc_request(
        "/v1/drop-offs",
        method="POST",
        expected=202,
        body={
            "drop_id": "e2e-drop-ok",
            "parcel_id": "e2e-pickup-ok",
            "locker_id": "locker-0002",
            "size": "M",
        },
    )

    drop_off = wait_for(
        "DPC drop-off completion",
        terminal_drop_off,
    )

    require(
        drop_off["state"] == "done",
        "Drop-off was not completed",
    )

    require(
        sql("dpc", """
            SELECT used
            FROM locker_cells
            WHERE locker_id = 'locker-0002'
              AND size = 'M'
        """) == "1",
        "Unexpected occupied cell count",
    )

    print("PASS: DPC drop-off and resource update")

    success = create_pickup(
        "e2e-pickup-ok",
        "e2e-pickup-success-key",
    )

    success_id = success["id"]

    completed = wait_operation(success_id)

    require(
        completed["status"] == "succeeded",
        "Pickup code operation failed",
    )

    payload = parse_result(completed)

    code = payload["pickupCode"]

    require(
        re.fullmatch(r"[0-9]{6}", code) is not None,
        "Invalid pickup code format",
    )

    require(
        payload["parcelId"] == "e2e-pickup-ok"
        and payload["operationId"] == success_id,
        "Pickup result does not match request",
    )

    require(
        sql("dpc", """
            SELECT pickup_code
            FROM pickup_codes
            WHERE parcel_id = 'e2e-pickup-ok'
        """) == code,
        "Web pickup code differs from DPC database",
    )

    print("PASS: pickup code delivered through Kafka")

    duplicate = create_pickup(
        "e2e-pickup-ok",
        "e2e-pickup-success-key",
    )

    require(
        duplicate["id"] == success_id,
        "Duplicate request created a new operation",
    )

    repeated = wait_operation(duplicate["id"])

    require(
        parse_result(repeated)["pickupCode"] == code,
        "Duplicate request changed pickup code",
    )

    print("PASS: Web request idempotency")

    failure = create_pickup(
        "e2e-pickup-missing",
        "e2e-pickup-failure-key",
    )

    failure_id = failure["id"]

    completed_failure = wait_operation(failure_id)

    require(
        completed_failure["status"] == "failed",
        "Missing DPC drop-off did not produce failure",
    )

    require(
        sql("dpc", """
            SELECT count(*)
            FROM pickup_codes
            WHERE parcel_id = 'e2e-pickup-missing'
        """) == "0",
        "Code was generated for a missing drop-off",
    )

    print("PASS: invalid pickup request rejected")

    def find_notifications():
        items = notification_items(before)

        relevant = [
            item for item in items
            if item["payload"].get("operationId")
            in {success_id, failure_id}
        ]

        found_ids = {
            item["payload"]["operationId"]
            for item in relevant
        }

        if found_ids == {success_id, failure_id}:
            return relevant

        return None

    notifications = wait_for(
        "Web notification history",
        find_notifications,
    )

    require(
        len(notifications) == 2,
        "Missing or duplicate notifications",
    )

    success_notification = next(
        item for item in notifications
        if item["payload"]["operationId"] == success_id
    )

    failure_notification = next(
        item for item in notifications
        if item["payload"]["operationId"] == failure_id
    )

    require(
        success_notification["type"] == "pickup_code.issued"
        and success_notification["payload"]["pickupCode"]
        == code,
        "Invalid success notification",
    )

    require(
        failure_notification["type"]
        == "pickup_code.issue_failed"
        and failure_notification["payload"]["error"]["code"]
        == "PARCEL_NOT_DROPPED"
        and bool(
            failure_notification["payload"]["error"]["message"]
        ),
        "Invalid failure notification",
    )

    print("PASS: success and failure notifications")

    print("")
    print("ALL WEB-DPC INTEGRATION CHECKS PASSED")


if __name__ == "__main__":
    main()
