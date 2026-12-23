#!/usr/bin/env python3
"""Exercise Web traffic while rebuilding app-a and app-b one at a time."""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import subprocess
import threading
import time
import urllib.error
import urllib.request
from collections import Counter
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]


def get_status(url: str, timeout: float = 4.0) -> tuple[int | str, str]:
    request = urllib.request.Request(url, headers={"Accept": "application/json"})
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.status, response.read(4096).decode("utf-8", "replace")
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read(4096).decode("utf-8", "replace")
    except Exception as exc:  # network errors are counted as technical errors
        return "network", type(exc).__name__


def wait_ready(url: str, name: str, timeout: float) -> None:
    deadline = time.monotonic() + timeout
    last = "no response"
    while time.monotonic() < deadline:
        status, body = get_status(url, timeout=2.0)
        last = f"HTTP {status}: {body[:160]}"
        if status == 200 and "ACCEPTING" in body:
            print(f"{name} is ready: {url}")
            return
        time.sleep(1.0)
    raise TimeoutError(f"{name} did not become ready within {timeout}s; last response: {last}")


def run_compose_update(service: str) -> None:
    command = [
        "docker", "compose", "up", "-d", "--build", "--no-deps", service
    ]
    print("+", " ".join(command), flush=True)
    subprocess.run(command, cwd=ROOT, check=True)


def worker(stop: threading.Event, counts: Counter, lock: threading.Lock,
           base_url: str) -> None:
    url = base_url.rstrip("/") + "/v1/lockers"
    while not stop.is_set():
        status, _ = get_status(url, timeout=4.0)
        with lock:
            counts["total"] += 1
            if status == 200:
                counts["success"] += 1
            else:
                counts["technical_errors"] += 1
                counts[f"status_{status}"] += 1


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base-url", default="http://localhost:8080")
    parser.add_argument("--app-a-ready-url", default="http://localhost:8001/ready")
    parser.add_argument("--app-b-ready-url", default="http://localhost:8002/ready")
    parser.add_argument("--duration-seconds", type=int, default=120)
    parser.add_argument("--concurrency", type=int, default=20)
    parser.add_argument("--ready-timeout-seconds", type=int, default=90)
    parser.add_argument("--max-error-rate", type=float, default=0.5)
    parser.add_argument(
        "--output",
        default="results/web-lr6/rolling-update-last.json",
        help="JSON result path relative to repository root",
    )
    args = parser.parse_args()

    if args.duration_seconds < 1 or args.concurrency < 1:
        parser.error("duration and concurrency must be positive")

    # Do not begin the experiment while either instance is already unready.
    wait_ready(args.app_a_ready_url, "app-a (before experiment)", args.ready_timeout_seconds)
    wait_ready(args.app_b_ready_url, "app-b (before experiment)", args.ready_timeout_seconds)

    stop = threading.Event()
    counts: Counter = Counter()
    lock = threading.Lock()
    started = time.monotonic()
    failed_update: str | None = None

    with concurrent.futures.ThreadPoolExecutor(max_workers=args.concurrency) as pool:
        workers = [
            pool.submit(worker, stop, counts, lock, args.base_url)
            for _ in range(args.concurrency)
        ]
        try:
            run_compose_update("app-a")
            wait_ready(args.app_a_ready_url, "app-a (updated)", args.ready_timeout_seconds)

            run_compose_update("app-b")
            wait_ready(args.app_b_ready_url, "app-b (updated)", args.ready_timeout_seconds)

            remaining = args.duration_seconds - (time.monotonic() - started)
            if remaining > 0:
                time.sleep(remaining)
        except Exception as exc:
            failed_update = f"{type(exc).__name__}: {exc}"
        finally:
            stop.set()
            for future in workers:
                future.result()

    duration = time.monotonic() - started
    total = counts["total"]
    errors = counts["technical_errors"]
    error_rate = (errors / total * 100.0) if total else 100.0

    result = {
        "baseUrl": args.base_url,
        "endpoint": "GET /v1/lockers",
        "concurrency": args.concurrency,
        "durationSeconds": round(duration, 3),
        "requests": total,
        "successfulRequests": counts["success"],
        "technicalErrors": errors,
        "technicalErrorRatePercent": round(error_rate, 4),
        "errorStatuses": {
            key.removeprefix("status_"): value
            for key, value in counts.items()
            if key.startswith("status_")
        },
        "updatedServicesInOrder": ["app-a", "app-b"],
        "updateFailure": failed_update,
        "thresholdPercent": args.max_error_rate,
        "passed": failed_update is None and total > 0 and error_rate <= args.max_error_rate,
    }

    output = ROOT / args.output
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")

    print(json.dumps(result, indent=2))
    print(f"Result written to {output.relative_to(ROOT)}")
    return 0 if result["passed"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
