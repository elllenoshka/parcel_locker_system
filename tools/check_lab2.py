#!/usr/bin/env python3
"""Самоперевірка ЛР2 (О2.1, О2.3, О2.4) для запущеного dpc-сервісу.

Робить приблизно те, що засіб викладача: надсилає POST /v1/compute із мінімальним тілом
(лише a, b, n, workers), шукає value, reference, error, wall_s, workers у полі result
і порівнює з еталоном за ВІДНОСНОЮ похибкою. Не замінює засіб викладача, але показує
типові помилки до здачі. Лише стандартна бібліотека Python 3.

Запуск (сервіс має працювати на :8000):
    python tools/check_lab2.py
    python tools/check_lab2.py --base http://localhost:8000 --token dev-token --bench-n 300000000

Значення tolerance, bench_n, параметр і назви режимів мають збігатися з checks.yaml.
"""

import argparse
import json
import statistics
import sys
import urllib.error
import urllib.request

FIELDS = ["value", "reference", "error", "wall_s", "workers"]
MODE_PARAM = "accumulation_mode"          # checks.yaml: dpc.compute.modes.param
MODES = ["shared_unsafe", "shared_locked", "local"]   # checks.yaml: dpc.compute.modes.values

failed = 0


def post(base, token, body, timeout=600):
    req = urllib.request.Request(
        base + "/v1/compute",
        data=json.dumps(body).encode(),
        headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode() or "null")
    except urllib.error.HTTPError as e:
        raw = e.read().decode()
        try:
            return e.code, json.loads(raw)
        except ValueError:
            return e.code, raw


def result_of(status, body):
    """Повертає (result, помилка). Поля мають лежати в body['result']."""
    if status not in (200, 201, 202):
        return None, f"HTTP {status}: {str(body)[:200]}"
    if not isinstance(body, dict) or not isinstance(body.get("result"), dict):
        return None, f"у відповіді немає об'єкта result: {str(body)[:200]}"
    missing = [f for f in FIELDS if f not in body["result"]]
    if missing:
        return None, f"у result немає полів {missing}"
    return body["result"], None


def rel_error(res):
    return abs(res["value"] - res["reference"]) / abs(res["reference"])


def report(ok, title, details=""):
    global failed
    if not ok:
        failed += 1
    print(f"[{'OK  ' if ok else 'FAIL'}] {title}" + (f" - {details}" if details else ""))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--base", default="http://localhost:8000")
    ap.add_argument("--token", default="dev-token")
    ap.add_argument("--a", type=float, default=0)
    ap.add_argument("--b", type=float, default=14)
    ap.add_argument("--n", type=int, default=1_000_000, help="n для О2.1 і О2.4")
    ap.add_argument("--tolerance", type=float, default=1e-6, help="відносна похибка, як у checks.yaml")
    ap.add_argument("--bench-n", type=int, default=300_000_000, help="n для О2.3, як у checks.yaml")
    ap.add_argument("--runs", type=int, default=3)
    args = ap.parse_args()

    print(f"== О2.1: мінімальне тіло {{a, b, n, workers}}, допуск {args.tolerance}")
    for workers in (1, 2, 4):
        body = {"a": args.a, "b": args.b, "n": args.n, "workers": workers}
        res, err = result_of(*post(args.base, args.token, body))
        if err:
            report(False, f"workers={workers}", err)
            continue
        rel = rel_error(res)
        report(rel <= args.tolerance and res["workers"] == workers,
               f"workers={workers}", f"value={res['value']:.9f} reference={res['reference']:.9f} rel={rel:.2e}")

    print(f"== О2.4: режими спільної суми (параметр {MODE_PARAM})")
    for mode in MODES:
        body = {"a": args.a, "b": args.b, "n": args.n, "workers": 4, MODE_PARAM: mode}
        res, err = result_of(*post(args.base, args.token, body))
        if err:
            report(False, mode, err)
            continue
        rel = rel_error(res)
        if mode == MODES[0]:
            report(rel > args.tolerance, f"{mode}: втрата оновлень має бути видна", f"rel={rel:.2e}")
        else:
            report(rel <= args.tolerance, f"{mode}: збігається з еталоном", f"rel={rel:.2e}")

    print(f"== О2.3: wall_s для n={args.bench_n}, {args.runs} запуски на кожне p")
    medians = {}
    for workers in (1, 2, 4):
        times = []
        for _ in range(args.runs):
            body = {"a": args.a, "b": args.b, "n": args.bench_n, "workers": workers}
            res, err = result_of(*post(args.base, args.token, body))
            if err:
                report(False, f"workers={workers}", err)
                break
            times.append(res["wall_s"])
        if len(times) == args.runs:
            medians[workers] = statistics.median(times)
            print(f"       p={workers}: медіана {medians[workers]:.3f} с, розкид {max(times) - min(times):.3f} с")
    if 1 in medians:
        report(medians[1] >= 1.0, "T1 не менше 1 с (інакше збільшіть bench-n)", f"T1={medians[1]:.3f} с")
        for p in (2, 4):
            if p in medians:
                sp = medians[1] / medians[p]
                print(f"       S{p} = {sp:.2f}, E{p} = {sp / p:.2f}")

    print()
    print("Підсумок:", "усе гаразд" if failed == 0 else f"{failed} перевірок не пройдено")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
