#!/usr/bin/env python3
"""Concurrent O1.4 race-condition check for the Java DPC API.

Usage:
  py -3 dpc_o14_race_test.py --expect unprotected
  py -3 dpc_o14_race_test.py --expect locked

The test expects a freshly reset test resource:
  locker_id=locker-race, size=M, total=1, used=0
and no existing drop_offs rows for this locker/size.
"""

from __future__ import annotations

import argparse
import json
import sys
import threading
import time
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor
from typing import Any


def request_json(
    base_url: str,
    token: str,
    method: str,
    path: str,
    payload: dict[str, Any] | None = None,
    timeout: float = 10.0,
) -> tuple[int, dict[str, str], Any]:
    url = base_url.rstrip("/") + path
    data = None if payload is None else json.dumps(payload).encode("utf-8")
    headers = {"Authorization": f"Bearer {token}", "Accept": "application/json"}
    if data is not None:
        headers["Content-Type"] = "application/json"

    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as response:
            raw = response.read().decode("utf-8")
            body = json.loads(raw) if raw else None
            return response.status, dict(response.headers.items()), body
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace")
        try:
            body = json.loads(raw) if raw else None
        except json.JSONDecodeError:
            body = raw
        return exc.code, dict(exc.headers.items()), body


def submit_one(
    index: int,
    barrier: threading.Barrier,
    base_url: str,
    token: str,
    locker_id: str,
) -> tuple[str, int, Any]:
    unique = uuid.uuid4().hex[:12]
    drop_id = f"o14-{index}-{unique}"
    payload = {
        "drop_id": drop_id,
        "parcel_id": f"parcel-{unique}",
        "locker_id": locker_id,
        "size": "M",
    }
    barrier.wait(timeout=10)
    status, _headers, body = request_json(
        base_url, token, "POST", "/v1/drop-offs", payload
    )
    return drop_id, status, body


def wait_for_terminal(
    base_url: str, token: str, drop_ids: list[str], timeout_seconds: float = 20.0
) -> dict[str, str]:
    terminal = {"done", "rejected", "failed"}
    states: dict[str, str] = {}
    deadline = time.monotonic() + timeout_seconds

    while time.monotonic() < deadline:
        all_terminal = True
        for drop_id in drop_ids:
            if states.get(drop_id) in terminal:
                continue
            status, _headers, body = request_json(
                base_url, token, "GET", f"/v1/drop-offs/{drop_id}"
            )
            if status != 200 or not isinstance(body, dict):
                all_terminal = False
                continue
            state = body.get("state")
            if isinstance(state, str):
                states[drop_id] = state
            if state not in terminal:
                all_terminal = False
        if all_terminal and len(states) == len(drop_ids):
            return states
        time.sleep(0.1)

    return states


def main() -> int:
    parser = argparse.ArgumentParser(description="Run the DPC O1.4 concurrency test")
    parser.add_argument("--base-url", default="http://localhost:8000")
    parser.add_argument("--token", default="dev-token")
    parser.add_argument("--locker-id", default="locker-race")
    parser.add_argument("--expect", choices=("unprotected", "locked"), required=True)
    args = parser.parse_args()

    print(f"O1.4 concurrency test: mode={args.expect}")
    print(f"API: {args.base_url}")
    print(f"Resource: {args.locker_id}, size=M; expected initial total=1, used=0")

    status, _headers, before = request_json(
        args.base_url,
        args.token,
        "GET",
        f"/v1/locker-cells/{args.locker_id}",
    )
    if status != 200 or not isinstance(before, dict):
        print(f"ERROR: cannot read test locker: HTTP {status}; body={before}")
        return 2

    before_cells = [c for c in before.get("cells", []) if c.get("size") == "M"]
    if len(before_cells) != 1:
        print(f"ERROR: expected exactly one M row, got: {before_cells}")
        return 2
    cell_before = before_cells[0]
    if cell_before.get("total") != 1 or cell_before.get("used") != 0 or cell_before.get("done") != 0:
        print("ERROR: test resource is not reset.")
        print("Run the SQL reset commands from the instructions before this test.")
        print(f"Current M cell: {cell_before}; invariant_ok={before.get('invariant_ok')}")
        return 2

    barrier = threading.Barrier(2)
    with ThreadPoolExecutor(max_workers=2) as executor:
        futures = [
            executor.submit(submit_one, i + 1, barrier, args.base_url, args.token, args.locker_id)
            for i in range(2)
        ]
        results = [future.result() for future in futures]

    accepted_ids: list[str] = []
    print("\nPOST /v1/drop-offs responses:")
    for drop_id, post_status, body in results:
        print(f"  {drop_id}: HTTP {post_status}; body={body}")
        if post_status == 202:
            accepted_ids.append(drop_id)

    if len(accepted_ids) != 2:
        print(f"FAIL: expected two accepted requests, got {len(accepted_ids)}")
        return 1

    states = wait_for_terminal(args.base_url, args.token, accepted_ids)
    print("\nFinal operation states:")
    for drop_id, state in states.items():
        print(f"  {drop_id}: {state}")

    status, _headers, after = request_json(
        args.base_url,
        args.token,
        "GET",
        f"/v1/locker-cells/{args.locker_id}",
    )
    if status != 200 or not isinstance(after, dict):
        print(f"FAIL: cannot read final resource: HTTP {status}; body={after}")
        return 1

    after_cells = [c for c in after.get("cells", []) if c.get("size") == "M"]
    if len(after_cells) != 1:
        print(f"FAIL: unexpected final resource data: {after_cells}")
        return 1

    cell = after_cells[0]
    print("\nResource after test:")
    print(json.dumps(after, indent=2, ensure_ascii=False))

    final_states = list(states.values())
    if len(final_states) != 2:
        print("FAIL: not all requests reached a terminal state before timeout")
        return 1

    if args.expect == "unprotected":
        passed = (
            final_states.count("done") == 2
            and cell.get("used") == 1
            and cell.get("done") == 2
            and after.get("invariant_ok") is False
        )
        explanation = "expected race: both operations are marked done, but only one cell is counted as used"
    else:
        passed = (
            final_states.count("done") == 1
            and final_states.count("rejected") == 1
            and cell.get("used") == 1
            and cell.get("done") == 1
            and after.get("invariant_ok") is True
        )
        explanation = "expected protection: one operation succeeds, the other is rejected, invariant is preserved"

    print(f"\nExpected: {explanation}")
    print("RESULT: PASS" if passed else "RESULT: FAIL")
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
