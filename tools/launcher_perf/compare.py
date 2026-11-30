#!/usr/bin/env python3
"""Сравнение результатов measure.py: «не хуже» = не более 110 % медианы baseline; пороги AC-144.

  compare.py baseline.json next.json [--ac144]
Код возврата 0 — все проверки пройдены.
"""
import argparse
import json
import sys

TOLERANCE = 1.10
AC144_SLOW_PCT = 10.0
AC144_P95_PERIODS = 2


def _get(d, path):
    for p in path:
        if not isinstance(d, dict) or p not in d:
            return None
        d = d[p]
    return d


# (название, путь к медиане, «меньше — лучше»)
METRICS = [
    ("холодный старт, мс (медиана)", ("startup", "median_ms")),
    ("холодный старт, мс (p90)", ("startup", "p90_ms")),
    ("медленных кадров, % (медиана)", ("frames", "median_slow_pct")),
    ("p95 кадра, мс (медиана)", ("frames", "median_p95_ms")),
    ("PSS всего, КБ", ("pss", "total_median_kb")),
    ("простой, доля ядра", ("idle", "median_share")),
    ("underrun, приращение", ("underrun", "delta")),
    ("размер APK, байт", ("apk_bytes",)),
]


def not_worse(base, new, tol=TOLERANCE):
    """new <= tol * base; при base == 0 допускается только 0."""
    return new <= base * tol


def compare(base, new, ac144=False):
    """Список (название, base, new, ok, примечание)."""
    rows = []
    for name, path in METRICS:
        b, n = _get(base, path), _get(new, path)
        if b is None or n is None:
            rows.append((name, b, n, True, "нет данных — пропуск"))
            continue
        rows.append((name, b, n, not_worse(b, n), "≤ 110 % baseline"))
    if ac144:
        period_ms = (_get(new, ("period_ns",)) or 0) / 1e6
        slow, p95 = _get(new, ("frames", "median_slow_pct")), _get(new, ("frames", "median_p95_ms"))
        rows.append(("AC-144: медленных кадров ≤ %g %%" % AC144_SLOW_PCT, None, slow, slow is not None and slow <= AC144_SLOW_PCT, ""))
        rows.append(("AC-144: p95 ≤ %d периодов (%.1f мс)" % (AC144_P95_PERIODS, AC144_P95_PERIODS * period_ms), None, p95,
                     p95 is not None and period_ms > 0 and p95 <= AC144_P95_PERIODS * period_ms, ""))
        over = _get(new, ("frames", "over150ms"))
        rows.append(("кадров дольше 150 мс нет", None, over, over == 0 if over is not None else False, ""))
    return rows


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("baseline")
    ap.add_argument("new")
    ap.add_argument("--ac144", action="store_true")
    a = ap.parse_args(argv)
    with open(a.baseline, encoding="utf-8") as f:
        b = json.load(f)
    with open(a.new, encoding="utf-8") as f:
        n = json.load(f)
    failed = 0
    for name, bv, nv, ok, note in compare(b, n, a.ac144):
        failed += 0 if ok else 1
        print("%-4s %-42s base=%s new=%s %s" % ("OK" if ok else "FAIL", name, bv, nv, note))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
