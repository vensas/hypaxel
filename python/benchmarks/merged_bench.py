"""Benchmark for reading merged ranges, against python-calamine's ``merged_cell_ranges``.

Usage: python benchmarks/merged_bench.py [rows] [--runs N]      (default 1_000_000 rows, 3 runs)

The file holds the same 10 mixed columns as the read benchmark, with inline strings, and the first
two cells of every tenth row merged: rows / 10 merged ranges stored after the cell data, like the
Rust benchmark's ``generate-merges``. Every case runs in a fresh process, so peak RSS (the whole
process, including native memory) is measured per case; the best of ``--runs`` runs is reported.
Each case prints the number of ranges (or non-empty cells) it read and a checksum over the 1-based
bounds, so the readers can be checked against each other.
"""

from __future__ import annotations

import datetime as dt
import os
import platform
import resource
import subprocess
import sys
import tempfile
import time

CATEGORIES = ["Hardware", "Software", "Services", "Consulting", "Support", "Training"]
HEADER = ["id", "name", "category", "price", "amount", "created", "active", "quantity", "comment", "ratio"]


def generate(path: str, n: int) -> None:
    import hypaxel

    start = dt.datetime(2024, 1, 1)
    with open(path, "wb") as f:
        w = hypaxel.Writer(f)
        ws = w.add_worksheet("Data")
        ws.write_row(HEADER)
        for i in range(n):
            ws.write_row(
                [i, f"Customer {i % 5000}", CATEGORIES[i % 6], i * 1.25, i * 0.01, start + dt.timedelta(minutes=i), i % 2 == 0, i * 3, f"Unique comment #{i}", i / 7]
            )
            if i % 10 == 0:
                ws.merge_cells(i + 1, 0, i + 1, 1)
        w.finish()


def checksum(ranges) -> tuple[int, int]:
    return len(ranges), sum(a + b + c + d for a, b, c, d in ranges)


def hypaxel_merged_ranges(path):
    import hypaxel

    with hypaxel.open_workbook(path) as wb:
        # merged_ranges is 0-based; the checksum sums Excel's 1-based numbers, as recorded.
        return checksum([(r1 + 1, c1 + 1, r2 + 1, c2 + 1) for r1, c1, r2, c2 in wb.merged_ranges(0)])


def hypaxel_rows(path):
    import hypaxel

    return sum(1 for row in hypaxel.iter_rows(path) for v in row if v is not None), 0


def calamine_merged_cell_ranges(path):
    from python_calamine import CalamineWorkbook

    sheet = CalamineWorkbook.from_path(path).get_sheet_by_index(0)
    return checksum([(r1 + 1, c1 + 1, r2 + 1, c2 + 1) for (r1, c1), (r2, c2) in sheet.merged_cell_ranges or []])


CASES = {
    "hypaxel merged_ranges": hypaxel_merged_ranges,
    "hypaxel iter_rows, every row": hypaxel_rows,
    "python-calamine merged_cell_ranges": calamine_merged_cell_ranges,
}


def peak_rss_bytes() -> int:
    """Peak resident memory of this process.

    On Linux ru_maxrss also counts the memory of the parent process this one was started from,
    up to the exec; VmHWM covers this process's own memory only.
    """
    if sys.platform.startswith("linux"):
        with open("/proc/self/status") as status:
            for line in status:
                if line.startswith("VmHWM:"):
                    return int(line.split()[1]) * 1024
    peak = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    return peak if sys.platform == "darwin" else peak * 1024


def child(name: str, path: str) -> None:
    import importlib

    importlib.import_module("python_calamine" if "calamine" in name else "hypaxel")
    started = time.perf_counter()
    count, total = CASES[name](path)
    elapsed = time.perf_counter() - started
    peak_bytes = peak_rss_bytes()
    print(f"{elapsed}\t{peak_bytes}\t{count}\t{total}")


def version(module: str) -> str:
    from importlib.metadata import PackageNotFoundError, version as v

    try:
        return v(module)
    except PackageNotFoundError:
        return "-"


def main() -> None:
    if len(sys.argv) > 1 and sys.argv[1] == "--child":
        child(sys.argv[2], sys.argv[3])
        return
    args = sys.argv[1:]
    runs = 3
    if "--runs" in args:
        at = args.index("--runs")
        runs = int(args[at + 1])
        del args[at : at + 2]
    n = int(args[0]) if args else 1_000_000

    with tempfile.TemporaryDirectory() as tmp:
        path = os.path.join(tmp, "merged.xlsx")
        generate(path, n)
        size = os.path.getsize(path) / 1e6
        print(f"{n:,} rows x 10 columns, {n // 10 + (n % 10 > 0):,} merged ranges, {size:.1f} MB, inline strings")
        print(f"Python {platform.python_version()}, {platform.machine()}, " + ", ".join(f"{m} {version(m)}" for m in ("hypaxel", "python-calamine")))
        if hasattr(os, "getloadavg"):
            print("load average before: " + " ".join(f"{x:.1f}" for x in os.getloadavg()))
        print(f"{'case':36} {'seconds':>8} {'peak RSS':>10} {'count':>12} {'checksum':>16}")
        for name in CASES:
            best = None
            for _ in range(runs):
                out = subprocess.run([sys.executable, __file__, "--child", name, path], capture_output=True, text=True)
                if out.returncode != 0:
                    print(f"{name:36} failed: {out.stderr.strip().splitlines()[-1] if out.stderr else out.returncode}")
                    break
                seconds, peak, count, total = out.stdout.split()
                if best is None or float(seconds) < best[0]:
                    best = (float(seconds), int(peak), int(count), int(total))
            if best:
                seconds, peak, count, total = best
                print(f"{name:36} {seconds:8.2f} {peak / 1e6:8.0f} MB {count:12,} {total:16,}")
        if hasattr(os, "getloadavg"):
            print("load average after: " + " ".join(f"{x:.1f}" for x in os.getloadavg()))


if __name__ == "__main__":
    main()
