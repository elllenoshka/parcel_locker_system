import hmac
import json
import os
import random
import threading
import time
import urllib.request

from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import ray


DPC_URL = os.environ.get("DPC_URL", "http://dpc:8000")
API_TOKEN = os.environ.get("API_TOKEN", "dev-token")
INTERNAL_TOKEN = os.environ["RAY_INTERNAL_TOKEN"]

FAILURE_MODE = os.environ.get("RAY_FAILURE_MODE", "none")
FAIL_DROP_ID = os.environ.get("RAY_FAIL_DROP_ID", "")

MIN_DELAY_MS = int(os.environ.get("RAY_SLOW_CALL_MIN_MS", "200"))
MAX_DELAY_MS = int(os.environ.get("RAY_SLOW_CALL_MAX_MS", "600"))

lock = threading.Lock()

metrics = {
    "in_flight": 0,
    "max_in_flight": 0,
    "completed": 0,
    "replayed_results": 0,
    "failed": 0,
}

worker_nodes = set()


@ray.remote(
    num_cpus=1,
    max_retries=3,
    retry_exceptions=True
)
def process_drop_off(
        payload,
        dpc_url,
        api_token,
        internal_token,
        failure_mode,
        fail_drop_id,
        min_delay,
        max_delay):

    time.sleep(random.uniform(min_delay, max_delay) / 1000)

    context = ray.get_runtime_context()

    task_id = str(context.get_task_id())
    node_id = str(context.get_node_id())

    request = urllib.request.Request(
        dpc_url + "/v1/internal/ray/effects",
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            "Authorization": "Bearer " + api_token,
            "X-Ray-Internal-Token": internal_token,
        },
        method="POST",
    )

    with urllib.request.urlopen(request, timeout=20) as response:
        result = json.loads(response.read())

    print(
        f"RAY_EFFECT_RESULT drop_id={payload['drop_id']} "
        f"task_id={task_id} node_id={node_id} "
        f"decision={result['decision']} "
        f"replayed={result['replayed']}",
        flush=True,
    )

    if (
        failure_mode == "after_effect_before_ack"
        and payload["drop_id"] == fail_drop_id
        and result["decision"] == "done"
        and not result["replayed"]
    ):
        print(
            "RAY_FAILURE_AFTER_EFFECT_BEFORE_ACK "
            f"drop_id={payload['drop_id']} "
            f"task_id={task_id}",
            flush=True,
        )

        os._exit(17)

    result["task_id"] = task_id
    result["node_id"] = node_id
    result["worker_pid"] = os.getpid()

    return result


class Handler(BaseHTTPRequestHandler):

    def send_json(self, status, data):
        body = json.dumps(data).encode("utf-8")

        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path != "/health":
            self.send_json(404, {"error": "not found"})
            return

        active_nodes = [
            node for node in ray.nodes()
            if node["Alive"]
            and node.get("Resources", {}).get("CPU", 0) > 0
        ]

        with lock:
            status = dict(metrics)
            status["worker_nodes_used"] = sorted(worker_nodes)

        status["ray_workers"] = len(active_nodes)
        status["status"] = "ok"

        self.send_json(200, status)

    def do_POST(self):
        if self.path != "/submit":
            self.send_json(404, {"error": "not found"})
            return

        authorization = self.headers.get("Authorization", "")

        if not hmac.compare_digest(
                authorization, "Bearer " + API_TOKEN):
            self.send_json(401, {"error": "unauthorized"})
            return

        try:
            length = int(self.headers.get("Content-Length", "0"))

            if length <= 0 or length > 8192:
                raise ValueError("invalid body length")

            payload = json.loads(self.rfile.read(length))

            required = {"drop_id", "parcel_id", "locker_id", "size"}

            if not isinstance(payload, dict) or set(payload) != required:
                raise ValueError("invalid request fields")

            if not all(isinstance(v, str) for v in payload.values()):
                raise ValueError("all fields must be strings")

        except (ValueError, TypeError, json.JSONDecodeError) as error:
            self.send_json(400, {"error": str(error)})
            return

        with lock:
            metrics["in_flight"] += 1

            metrics["max_in_flight"] = max(
                metrics["max_in_flight"],
                metrics["in_flight"],
            )

        ref = None

        try:
            ref = process_drop_off.remote(
                payload,
                DPC_URL,
                API_TOKEN,
                INTERNAL_TOKEN,
                FAILURE_MODE,
                FAIL_DROP_ID,
                MIN_DELAY_MS,
                MAX_DELAY_MS,
            )

            result = ray.get(ref, timeout=90)

            with lock:
                metrics["completed"] += 1

                if result["replayed"]:
                    metrics["replayed_results"] += 1

                worker_nodes.add(result["node_id"])

            print(
                "RAY_TASK_COMPLETED "
                f"drop_id={payload['drop_id']} "
                f"task_id={result['task_id']} "
                f"replayed={result['replayed']}",
                flush=True,
            )

            self.send_json(200, result)

        except Exception as error:
            if ref is not None:
                ray.cancel(ref, force=True)

            with lock:
                metrics["failed"] += 1

            print(f"RAY_TASK_FAILED {error}", flush=True)

            self.send_json(
                503,
                {"error": "Ray task failed"},
            )

        finally:
            with lock:
                metrics["in_flight"] -= 1


if __name__ == "__main__":
    if MIN_DELAY_MS < 0 or MAX_DELAY_MS < MIN_DELAY_MS:
        raise ValueError("Invalid delay configuration")

    ray.init(address="auto", log_to_driver=True)

    server = ThreadingHTTPServer(
        ("0.0.0.0", 8090),
        Handler,
    )

    print("RAY_GATEWAY_STARTED", flush=True)

    server.serve_forever()
