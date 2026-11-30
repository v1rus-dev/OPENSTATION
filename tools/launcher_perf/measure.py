#!/usr/bin/env python3
"""Замеры лаунчера по протоколу спецификации (docs/specs/2026-11-30-tv-launcher-rewrite.md, «Протокол замеров»).

Python stdlib + adb. Разбор `dumpsys` — чистые функции (без устройства), запуск — классы/функции ниже.

  measure.py --serial 192.168.1.141:5555 all --package com.openstation.launcher --scenario scenarios/legacy_nav.txt --out r.json
  measure.py ... startup | frames | pss | idle | underrun

Метрики: кадры (gfxinfo framestats раз в секунду, дедупликация по IntendedVsync), холодный старт
(force-stop, 5 с, `am start -W`, 10 запусков, первый отброшен), PSS (TOTAL PSS по процессам, 3 замера после 30 с),
простой (Δ utime+stime за 60 с / CLK_TCK*60), underrun (счётчик дорожки по session id, иначе задержанные записи
выходного потока; метод записывается в результат).
"""
import argparse
import json
import math
import re
import subprocess
import sys
import threading
import time
from pathlib import Path

# CLK_TCK ядра Android (USER_HZ) — 100; `getconf` на устройстве нет.
CLK_TCK = 100
INT64_MAX = 9223372036854775807


# ---------------------------------------------------------------- статистика

def median(values):
    v = sorted(values)
    if not v:
        raise ValueError("пустой список")
    n = len(v)
    return v[n // 2] if n % 2 else (v[n // 2 - 1] + v[n // 2]) / 2


def percentile(values, p):
    """Nearest-rank: p в (0, 100]."""
    v = sorted(values)
    if not v:
        raise ValueError("пустой список")
    return v[max(0, math.ceil(p / 100 * len(v)) - 1)]


# ---------------------------------------------------------------- чистые разборщики dumpsys

def parse_refresh_period_ns(display_dump):
    """Период обновления активного режима (нс) из `dumpsys display`.

    Берётся fps режима `modeId` из DisplayDeviceInfo; если не найден — первая строка PhysicalDisplayInfo.
    """
    m = re.search(r"modeId (\d+)", display_dump)
    if m:
        mode = re.search(r"\{id=%s,[^}]*?fps=([\d.]+)\}" % m.group(1), display_dump)
        if mode:
            return round(1e9 / float(mode.group(1)))
    m = re.search(r"PhysicalDisplayInfo\{[^}]*?([\d.]+) fps", display_dump)
    if m:
        return round(1e9 / float(m.group(1)))
    raise ValueError("не найдена частота дисплея в dumpsys display")


def parse_framestats(dump):
    """Строки между `---PROFILEDATA---` -> список словарей {колонка: int}.

    Пропускаются кадры с ненулевым Flags (по документации Android — недостоверные) и незавершённые.
    """
    lines = dump.splitlines()
    marks = [i for i, l in enumerate(lines) if l.strip() == "---PROFILEDATA---"]
    if len(marks) < 2:
        return []
    block = lines[marks[0] + 1:marks[1]]
    if not block:
        return []
    cols = [c for c in block[0].strip().split(",") if c]
    rows = []
    for l in block[1:]:
        parts = [p for p in l.strip().split(",") if p != ""]
        if len(parts) < len(cols):
            continue
        try:
            row = {c: int(parts[i]) for i, c in enumerate(cols)}
        except ValueError:
            continue
        if row["Flags"] != 0 or row["IntendedVsync"] == INT64_MAX or row["FrameCompleted"] <= 0 or row["FrameCompleted"] == INT64_MAX:
            continue
        rows.append(row)
    return rows


class FrameCollector:
    """Накопление кадров из повторных вычиток буфера (120 кадров); повторы — по IntendedVsync."""

    def __init__(self):
        self._seen = set()
        self.durations_ns = []

    def add(self, rows):
        added = 0
        for r in rows:
            key = r["IntendedVsync"]
            if key in self._seen:
                continue
            self._seen.add(key)
            self.durations_ns.append(r["FrameCompleted"] - r["IntendedVsync"])
            added += 1
        return added

    def summary(self, period_ns):
        d = self.durations_ns
        if not d:
            return {"frames": 0, "slow": 0, "slow_pct": 0.0, "p95_ms": 0.0, "max_ms": 0.0, "over150ms": 0}
        slow = sum(1 for x in d if x > period_ns)
        return {
            "frames": len(d),
            "slow": slow,
            "slow_pct": round(100.0 * slow / len(d), 2),
            "p95_ms": round(percentile(d, 95) / 1e6, 2),
            "max_ms": round(max(d) / 1e6, 2),
            "over150ms": sum(1 for x in d if x > 150e6),
        }


def parse_start_total_time(text):
    """`am start -W` -> (TotalTime мс, Activity). Исключение, если запуск не завершился."""
    m = re.search(r"TotalTime:\s*(\d+)", text)
    if not m or "Complete" not in text:
        raise ValueError("am start -W без TotalTime/Complete: %r" % text[:200])
    a = re.search(r"Activity:\s*(\S+)", text)
    return int(m.group(1)), (a.group(1) if a else "")


def parse_meminfo_total_pss_kb(dump):
    """TOTAL PSS (КБ) из `dumpsys meminfo <pid>`: строка `TOTAL PSS:` (новые API) или колонка Pss Total в строке `TOTAL`."""
    m = re.search(r"TOTAL PSS:\s*(\d+)", dump)
    if m:
        return int(m.group(1))
    for l in dump.splitlines():
        m = re.match(r"\s*TOTAL\s+(\d+)\s", l)
        if m:
            return int(m.group(1))
    raise ValueError("нет строки TOTAL в dumpsys meminfo")


def parse_proc_stat_ticks(text):
    """utime + stime (тики) из /proc/<pid>/stat. Имя процесса в скобках может содержать пробелы и `)`."""
    tail = text[text.rindex(")") + 2:].split()
    # после `)`: state(0) ppid ... utime — поле 14 исходной нумерации = индекс 11, stime = 12
    return int(tail[11]) + int(tail[12])


def cpu_share(ticks_start, ticks_end, seconds, clk_tck=CLK_TCK):
    """Доля одного ядра."""
    return (ticks_end - ticks_start) / (clk_tck * seconds)


def pids_for_package(ps_output, package):
    """`ps -A` -> {имя процесса: pid} для процессов пакета (`pkg` и `pkg:suffix`)."""
    res = {}
    for l in ps_output.splitlines():
        parts = l.split()
        if len(parts) < 9:
            continue
        name = parts[-1]
        if name == package or name.startswith(package + ":"):
            try:
                res[name] = int(parts[1])
            except ValueError:
                pass
    return res


_TRACK_COLS_FIX = (("Chn mask", "Chn_mask"), ("L dB", "L_dB"), ("R dB", "R_dB"), ("VS dB", "VS_dB"))


def parse_audio_flinger(dump):
    """Выходные потоки `dumpsys media.audio_flinger` -> [{name, raw_partial, raw_empty, tracks: [...]}].

    Дорожка: {name, active, client, session, underruns} (колонка Underruns — счётчик дорожки).
    """
    threads, cur, cols = [], None, None
    for l in dump.splitlines():
        m = re.match(r"Output thread \S+, name (\S+),", l)
        if m:
            cur = {"name": m.group(1), "raw_partial": None, "raw_empty": None, "tracks": []}
            threads.append(cur)
            cols = None
            continue
        if cur is None:
            continue
        if re.match(r"(Input thread|Global session refs|Effect chains)", l):
            cur, cols = None, None
            continue
        m = re.search(r"raw underrun counters: partial=(\d+) empty=(\d+)", l)
        if m:
            cur["raw_partial"], cur["raw_empty"] = int(m.group(1)), int(m.group(2))
            continue
        if re.match(r"\s+T Name Active Client Session", l):
            h = l
            for a, b in _TRACK_COLS_FIX:
                h = h.replace(a, b)
            cols = h.split()
            continue
        if cols is not None:
            parts = l.split()
            # у дорожек без типа (не fast) колонка T пуста: строка начинается с имени дорожки (число)
            if parts and parts[0].isdigit():
                parts = [""] + parts
            if len(parts) > 2 and (parts[0] == "" or len(parts[0]) == 1):
                try:
                    row = dict(zip(cols, parts))
                    cur["tracks"].append({
                        "name": row["Name"], "active": row["Active"] == "yes", "client": int(row["Client"]),
                        "session": int(row["Session"]), "underruns": int(row["Underruns"]),
                    })
                    continue
                except (KeyError, ValueError):
                    pass
            if l.strip() == "" or not l.startswith(" "):
                cols = None
    return threads


def parse_media_player_sessions(dump):
    """`dumpsys media.player` -> {pid клиента: [audio session id]} (MediaPlayer приложения -> его дорожки)."""
    res, pid = {}, None
    for l in dump.splitlines():
        m = re.match(r"\s+pid\((\d+)\)", l)
        if m:
            pid = int(m.group(1))
            continue
        m = re.search(r"session Id\((\d+)\)", l)
        if m and pid is not None:
            res.setdefault(pid, []).append(int(m.group(1)))
    return res


def underrun_count(threads, session=None):
    """(метод, значение). С session — счётчик дорожки; без него — задержанные записи выходного потока
    (raw underrun counters partial+empty, сумма по потокам)."""
    if session is not None:
        vals = [t["underruns"] for th in threads for t in th["tracks"] if t["session"] == session]
        if vals:
            return "track_counter", sum(vals)
    total = sum((th["raw_partial"] or 0) + (th["raw_empty"] or 0) for th in threads)
    return "thread_raw_underruns", total


# ---------------------------------------------------------------- устройство

class Adb:
    def __init__(self, serial=None, adb="adb"):
        self.base = [adb] + (["-s", serial] if serial else [])

    def run(self, args, timeout=60):
        return subprocess.run(self.base + list(args), capture_output=True, text=True, timeout=timeout).stdout

    def shell(self, cmd, timeout=60):
        return self.run(["shell", cmd], timeout)


def refresh_period_ns(adb):
    return parse_refresh_period_ns(adb.shell("dumpsys display"))


def find_pids(adb, package):
    return pids_for_package(adb.shell("ps -A"), package)


def measure_startup(adb, package, component, launches=10, sleep=time.sleep):
    """force-stop, 5 с, am start -W; первый запуск отбрасывается."""
    times = []
    for _ in range(launches):
        adb.shell("am force-stop " + package)
        sleep(5)
        ms, activity = parse_start_total_time(adb.shell("am start -W -n " + component))
        if not activity.startswith(package):
            raise RuntimeError("запуск перехвачен другой Activity: " + activity)
        times.append(ms)
    kept = times[1:]
    return {"launches_ms": times, "median_ms": median(kept), "p90_ms": percentile(kept, 90)}


def collect_frames(adb, package, seconds, period_ns, poll=1.0, sleep=time.sleep, stop=None):
    adb.shell("dumpsys gfxinfo %s reset" % package)
    fc = FrameCollector()
    end = time.monotonic() + seconds
    while time.monotonic() < end and not (stop and stop.is_set()):
        sleep(poll)
        fc.add(parse_framestats(adb.shell("dumpsys gfxinfo %s framestats" % package)))
    return fc.summary(period_ns)


def measure_frames(adb, package, scenario_keys, period_ns, runs=5, warmup=1, pause=0.4):
    """Прогоны сценария навигации; кадры вычитываются раз в секунду. Возвращает сводку по измеряемым прогонам."""
    from tools.launcher_perf import nav_scenario
    results = []
    for i in range(warmup + runs):
        stop = threading.Event()
        holder = {}

        def poll():
            holder["s"] = collect_frames(adb, package, 10 ** 6, period_ns, stop=stop)

        th = threading.Thread(target=poll)
        th.start()
        nav_scenario.run(adb, scenario_keys, pause=pause)
        time.sleep(1.5)
        stop.set()
        th.join()
        if i >= warmup:
            results.append(holder["s"])
    return {
        "runs": results,
        "median_slow_pct": median([r["slow_pct"] for r in results]),
        "median_p95_ms": median([r["p95_ms"] for r in results]),
        "max_ms": max(r["max_ms"] for r in results),
        "over150ms": sum(r["over150ms"] for r in results),
    }


def measure_pss(adb, package, samples=3, settle=30, gap=2, sleep=time.sleep):
    sleep(settle)
    per = {}
    for i in range(samples):
        for name, pid in find_pids(adb, package).items():
            per.setdefault(name, []).append(parse_meminfo_total_pss_kb(adb.shell("dumpsys meminfo %d" % pid)))
        if i + 1 < samples:
            sleep(gap)
    out = {n: {"samples_kb": v, "median_kb": median(v)} for n, v in per.items()}
    return {"per_process": out, "total_median_kb": sum(v["median_kb"] for v in out.values())}


def measure_idle(adb, package, seconds=60, runs=5, warmup=1, sleep=time.sleep):
    res = []
    for i in range(warmup + runs):
        t0 = {n: parse_proc_stat_ticks(adb.shell("cat /proc/%d/stat" % p)) for n, p in find_pids(adb, package).items()}
        sleep(seconds)
        t1 = {n: parse_proc_stat_ticks(adb.shell("cat /proc/%d/stat" % p)) for n, p in find_pids(adb, package).items()}
        share = sum(cpu_share(t0[n], t1[n], seconds) for n in t0 if n in t1)
        if i >= warmup:
            res.append(round(share, 4))
    return {"runs": res, "median_share": median(res)}


def underrun_snapshot(adb, session=None, pids=()):
    """(метод, значение). session None и pids заданы — session id берётся из `dumpsys media.player` по pid клиента."""
    if session is None and pids:
        sess = parse_media_player_sessions(adb.shell("dumpsys media.player", timeout=30))
        found = [x for p in pids for x in sess.get(p, [])]
        session = found[0] if found else None
    th = parse_audio_flinger(adb.shell("dumpsys media.audio_flinger", timeout=30))
    method, value = underrun_count(th, session)
    return method, value, session


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial")
    ap.add_argument("what", choices=["startup", "frames", "pss", "idle", "underrun", "all"])
    ap.add_argument("--package", default="com.openstation.launcher")
    ap.add_argument("--component", help="по умолчанию <package>/.MainActivity")
    ap.add_argument("--scenario", help="файл сценария навигации (frames/underrun/all)")
    ap.add_argument("--session", type=int, help="audio session id (underrun)")
    ap.add_argument("--runs", type=int, default=5)
    ap.add_argument("--out")
    a = ap.parse_args(argv)
    from tools.launcher_perf import nav_scenario
    adb = Adb(a.serial)
    comp = a.component or a.package + "/.MainActivity"
    res = {"package": a.package, "serial": a.serial}
    period = refresh_period_ns(adb)
    res["period_ns"] = period
    if a.what in ("startup", "all"):
        res["startup"] = measure_startup(adb, a.package, comp)
    keys = nav_scenario.load_scenario(a.scenario) if a.scenario else None
    if a.what in ("frames", "all"):
        if not keys:
            ap.error("--scenario обязателен для frames/all")
        res["frames"] = measure_frames(adb, a.package, keys, period, runs=a.runs)
    if a.what in ("pss", "all"):
        res["pss"] = measure_pss(adb, a.package)
    if a.what in ("idle", "all"):
        res["idle"] = measure_idle(adb, a.package, runs=a.runs)
    if a.what == "underrun":
        pids = list(find_pids(adb, a.package).values())
        before = underrun_snapshot(adb, a.session, pids)
        if keys:
            nav_scenario.run(adb, keys)
        after = underrun_snapshot(adb, a.session, pids)
        res["underrun"] = {"method": after[0], "session": after[2], "delta": after[1] - before[1]}
    text = json.dumps(res, ensure_ascii=False, indent=1)
    if a.out:
        Path(a.out).write_text(text + "\n", encoding="utf-8")
    print(text)
    return 0


if __name__ == "__main__":
    sys.path.insert(0, str(Path(__file__).resolve().parents[2]))
    sys.exit(main())
