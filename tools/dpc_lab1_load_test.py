#!/usr/bin/env python3
"""Load checks for DPC Lab 1 (O1.2 and O1.3).

Uses only Python's standard library. The DPC application itself remains Java/Spring Boot.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import math
import threading
import time
import urllib.error
import urllib.request
import uuid
from collections import Counter
from typing import Any


TERMINAL_STATES = {"done", "rejected", "failed"}


def request_json(
    base_url: str,
    path: str,
    token: str,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    timeout: float = 5.0,
) -> tuple[int, dict[str, Any], dict[str, str]]:
    """Send one HTTP request and return status, parsed JSON and response headers."""
    url = base_url.rstrip("/") + path
    headers = {"Accept": "application/json"}
    if path.startswith("/v1/"):
        headers["Authorization"] = f"Bearer {token}"

    data = None
    if payload is not None:
        data = json.dumps(payload).encode("utf-8")
        headers["Content-Type"] = "application/json"

    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as response:
            raw = response.read().decode("utf-8", errors="replace")
            status = response.status
            response_headers = {k.lower(): v for k, v in response.headers.items()}
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace")
        status = exc.code
        response_headers = {k.lower(): v for k, v in exc.headers.items()}

    try:
        body = json.loads(raw) if raw else {}
    except json.JSONDecodeError:
        body = {"raw": raw}

    return status, body, response_headers


def percentile(values: list[float], p: float) -> float | None:
    """Nearest-rank percentile."""
    if not values:
        return None
    ordered = sorted(values)
    index = max(0, math.ceil(p * len(ordered)) - 1)
    return ordered[index]


class HealthSampler(threading.Thread):
    def __init__(self, base_url: str, token: str, interval: float) -> None:
        super().__init__(name="health-sampler", daemon=True)
        self.base_url = base_url
        self.token = token
        self.interval = interval
        self.stop_event = threading.Event()
        self.latencies_ms: list[float] = []
        self.errors = 0

    def run(self) -> None:
        while not self.stop_event.is_set():
            started = time.perf_counter()
            try:
                status, _, _ = request_json(
                    self.base_url, "/health", self.token, timeout=3.0
                )
                elapsed_ms = (time.perf_counter() - started) * 1000.0
                if status == 200:
                    self.latencies_ms.append(elapsed_ms)
                else:
                    self.errors += 1
            except (OSError, TimeoutError, urllib.error.URLError):
                self.errors += 1
            self.stop_event.wait(self.interval)

    def stop(self) -> None:
        self.stop_event.set()
        self.join(timeout=5.0)


def submit_one(args: argparse.Namespace, index: int) -> dict[str, Any]:
    unique = uuid.uuid4().hex
    drop_id = f"load-{index}-{unique}"
    payload = {
        "drop_id": drop_id,
        "parcel_id": f"parcel-{unique}",
        "locker_id": args.locker_id,
        "size": args.size,
    }

    try:
        status, body, headers = request_json(
            args.base_url,
            "/v1/drop-offs",
            args.token,
            method="POST",
            payload=payload,
            timeout=args.request_timeout,
        )
        return {
            "drop_id": drop_id,
            "status": status,
            "retry_after": headers.get("retry-after"),
            "body": body,
        }
    except (OSError, TimeoutError, urllib.error.URLError) as exc:
        return {"drop_id": drop_id, "status": 0, "error": str(exc)}


def wait_for_terminal(args: argparse.Namespace, drop_id: str) -> str:
    deadline = time.monotonic() + args.wait_timeout
    while time.monotonic() < deadline:
        try:
            status, body, _ = request_json(
                args.base_url,
                f"/v1/drop-offs/{drop_id}",
                args.token,
                timeout=args.request_timeout,
            )
            if status == 200:
                state = str(body.get("state", "unknown"))
                if state in TERMINAL_STATES:
                    return state
        except (OSError, TimeoutError, urllib.error.URLError):
            pass
        time.sleep(0.10)
    return "timeout"


def main() -> int:
    parser = argparse.ArgumentParser(
        description="DPC Lab 1 load test for bounded queue, workers and /health p95"
    )
    parser.add_argument("--base-url", default="http://localhost:8000")
    parser.add_argument("--token", default="dev-token")
    parser.add_argument("--locker-id", default="locker-load")
    parser.add_argument("--size", choices=["S", "M", "L"], default="M")
    parser.add_argument("--count", type=int, default=100)
    parser.add_argument("--concurrency", type=int, default=60)
    parser.add_argument("--queue-capacity", type=int, default=5)
    parser.add_argument("--workers", type=int, default=1)
    parser.add_argument("--health-interval", type=float, default=0.02)
    parser.add_argument("--health-limit-ms", type=float, default=100.0)
    parser.add_argument("--request-timeout", type=float, default=5.0)
    parser.add_argument("--wait-timeout", type=float, default=120.0)
    expected = parser.add_mutually_exclusive_group()
    expected.add_argument(
        "--expect-overload",
        action="store_true",
        help="For O1.2: require 429 with a positive Retry-After and health p95 <= limit",
    )
    expected.add_argument(
        "--expect-all-accepted",
        action="store_true",
        help="For O1.3: require every submitted request to return 202",
    )
    args = parser.parse_args()

    if args.count < 1 or args.concurrency < 1:
        parser.error("--count and --concurrency must be greater than zero")

    print("DPC Lab 1 load experiment")
    print(f"API: {args.base_url}")
    print(
        f"Expected configuration: QUEUE_CAPACITY={args.queue_capacity}, "
        f"WORKERS={args.workers}"
    )
    print(f"Requests: {args.count}; concurrent clients: {args.concurrency}")
    print("Starting /health sampler...")

    sampler = HealthSampler(args.base_url, args.token, args.health_interval)
    sampler.start()
    time.sleep(0.2)

    with concurrent.futures.ThreadPoolExecutor(
        max_workers=args.concurrency
    ) as executor:
        post_results = list(executor.map(lambda i: submit_one(args, i), range(args.count)))

    accepted_ids = [r["drop_id"] for r in post_results if r["status"] == 202]
    status_counts = Counter(str(r["status"]) for r in post_results)
    overloaded = [r for r in post_results if r["status"] == 429]
    def valid_retry_after(value: str | None) -> bool:
        try:
            return value is not None and int(value) > 0
        except ValueError:
            return False

    retry_after_ok = all(valid_retry_after(r.get("retry_after")) for r in overloaded)

    print("\nPOST response counts:")
    for status, count in sorted(status_counts.items()):
        print(f"  HTTP {status}: {count}")

    if overloaded:
        print(
            f"429 Retry-After headers: "
            f"{'present on all 429 responses' if retry_after_ok else 'MISSING on at least one response'}"
        )

    print(f"\nWaiting for {len(accepted_ids)} accepted requests to finish...")
    terminal_counts: Counter[str] = Counter()
    if accepted_ids:
        with concurrent.futures.ThreadPoolExecutor(
            max_workers=min(20, len(accepted_ids))
        ) as executor:
            for state in executor.map(lambda drop_id: wait_for_terminal(args, drop_id), accepted_ids):
                terminal_counts[state] += 1

    # Keep the sampler running through request processing so /health is measured
    # while the workers are busy, not only during the short POST burst.
    sampler.stop()

    print("\nFinal states of accepted requests:")
    if terminal_counts:
        for state, count in sorted(terminal_counts.items()):
            print(f"  {state}: {count}")
    else:
        print("  no accepted requests")

    latencies = sampler.latencies_ms
    print(f"\n/health successful samples: {len(latencies)}; errors: {sampler.errors}")
    if latencies:
        for name, p in (("p50", 0.50), ("p95", 0.95), ("p99", 0.99)):
            value = percentile(latencies, p)
            print(f"  {name}: {value:.2f} ms")
        health_p95 = percentile(latencies, 0.95)
        print(
            f"  p95 limit {args.health_limit_ms:.2f} ms: "
            f"{'PASS' if health_p95 is not None and health_p95 <= args.health_limit_ms else 'CHECK'}"
        )
    else:
        health_p95 = None
        print("  no successful /health measurements")

    failures: list[str] = []
    if args.expect_overload and not overloaded:
        failures.append("No HTTP 429 observed; queue saturation was not demonstrated")
    if args.expect_all_accepted and len(accepted_ids) != args.count:
        failures.append(
            f"Expected {args.count} HTTP 202 responses, received {len(accepted_ids)}"
        )
    if overloaded and not retry_after_ok:
        failures.append("At least one HTTP 429 response had no Retry-After header")
    if len(accepted_ids) != sum(terminal_counts.values()):
        failures.append("Not all accepted requests reached a terminal state")
    if args.expect_overload and (health_p95 is None or health_p95 > args.health_limit_ms):
        failures.append("/health p95 is missing or exceeds the configured limit")

    if failures:
        print("\nRESULT: CHECK / NOT PASSED")
        for failure in failures:
            print(f"  - {failure}")
        return 1

    print("\nRESULT: PASS for the selected load-test conditions")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
