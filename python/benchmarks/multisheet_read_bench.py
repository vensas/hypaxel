"""Import benchmark: reading a large workbook with many sheets.

Usage: python benchmarks/multisheet_read_bench.py [scale] [--keep PATH] [--timeout SECONDS]

Models a data import: one workbook of about 60 MB (scale 1.0) with eight sheets of different
shapes (5,000 to 300,000 rows, 8 to 40 columns) and a shared string table, as Excel saves it.
Two scenarios are measured:

- all sheets: every sheet is read, as an import that loads the whole workbook does;
- one sheet: only the last sheet is read, as an import that needs a single tab does.

Every reader runs in a fresh process, so peak RSS (the whole process, including native memory) is
measured per library; imports are not timed. Each run reports the number of non-empty cells it
produced, so the readers can be checked against each other. A reader that exceeds the timeout
(default 900 s) is reported as such.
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

SHEETS = [
    ("Orders", 300_000, 20),
    ("Parts", 150_000, 30),
    ("Prices", 200_000, 8),
    ("Stock", 100_000, 10),
    ("Variants", 50_000, 40),
    ("Vehicles", 20_000, 35),
    ("Suppliers", 5_000, 15),
    ("Equipment", 80_000, 12),
]

CODES = [f"{p}-{n:04d}" for p in ("A", "B", "C", "D", "E", "F", "G", "H") for n in range(500)]
STATES = ["open", "released", "blocked", "shipped", "cancelled", "in review"]
START = dt.datetime(2024, 1, 1)


def cell(kind: int, i: int, j: int):
    if kind == 0:
        return i * 31 + j
    if kind == 1:
        return CODES[(i * 7 + j) % len(CODES)]
    if kind == 2:
        return (i * 13 + j) * 0.37
    if kind == 3:
        return STATES[(i + j) % len(STATES)]
    if kind == 4:
        return START + dt.timedelta(minutes=i * 3 + j)
    if kind == 5:
        return (i + j) % 3 == 0
    if kind == 6:
        return f"Item {i}-{j} description"
    return round((i % 1000) * 1.05 + j, 2)


def shape(rows: int, cols: int, scale: float) -> tuple[int, list[int]]:
    return max(1, int(rows * scale)), [j % 8 for j in range(cols)]


def generate(path: str, scale: float) -> None:
    import hypaxel

    with open(path, "wb") as f:
        w = hypaxel.Writer(f, shared_strings=True)
        for name, rows, cols in SHEETS:
            n, kinds = shape(rows, cols, scale)
            ws = w.add_worksheet(name)
            ws.write_row([f"{name.lower()}_{j + 1}" for j in range(cols)])
            ws.write_rows([cell(k, i, j) for j, k in enumerate(kinds)] for i in range(n))
        w.finish()


def count_rows(rows) -> int:
    return sum(1 for row in rows for v in row if v is not None)


def count_frame(df) -> int:
    width = df.width if hasattr(df, "width") else df.shape[1]
    if hasattr(df, "null_count"):
        return int(df.height * width - sum(df.null_count().row(0))) + width
    return int(df.notna().sum().sum()) + width


# All sheets

def hypaxel_all(path):
    import hypaxel

    with hypaxel.open_workbook(path) as wb:
        return sum(count_rows(wb.rows(name)) for name in wb.sheet_names)


def hypaxel_records_all(path):
    import hypaxel

    with hypaxel.open_workbook(path) as wb:
        names = wb.sheet_names
    n = 0
    for name in names:
        width = 0
        for record in hypaxel.iter_records(path, name):
            width = len(record)
            n += sum(1 for v in record.values() if v is not None)
        n += width
    return n


def hypaxel_pandas_all(path):
    import hypaxel

    with hypaxel.open_workbook(path) as wb:
        names = wb.sheet_names
    return sum(count_frame(hypaxel.read_dataframe(path, name)) for name in names)


def openpyxl_read_only_all(path):
    import openpyxl

    wb = openpyxl.load_workbook(path, read_only=True)
    n = sum(count_rows(ws.iter_rows(values_only=True)) for ws in wb.worksheets)
    wb.close()
    return n


def openpyxl_full_all(path):
    import openpyxl

    wb = openpyxl.load_workbook(path)
    return sum(count_rows(ws.iter_rows(values_only=True)) for ws in wb.worksheets)


def calamine_all(path):
    from python_calamine import CalamineWorkbook

    wb = CalamineWorkbook.from_path(path)
    return sum(count_rows(wb.get_sheet_by_name(name).iter_rows()) for name in wb.sheet_names)


def pandas_openpyxl_all(path):
    import pandas as pd

    return sum(count_frame(df) for df in pd.read_excel(path, sheet_name=None, engine="openpyxl").values())


def pandas_calamine_all(path):
    import pandas as pd

    return sum(count_frame(df) for df in pd.read_excel(path, sheet_name=None, engine="calamine").values())


def fastexcel_all(path):
    import fastexcel

    reader = fastexcel.read_excel(path)
    return sum(count_frame(reader.load_sheet(name).to_polars()) for name in reader.sheet_names)


# One sheet (the last one)

LAST = len(SHEETS) - 1


def hypaxel_one(path):
    import hypaxel

    return count_rows(hypaxel.iter_rows(path, LAST))


def openpyxl_read_only_one(path):
    import openpyxl

    wb = openpyxl.load_workbook(path, read_only=True)
    n = count_rows(wb.worksheets[LAST].iter_rows(values_only=True))
    wb.close()
    return n


def openpyxl_full_one(path):
    import openpyxl

    return count_rows(openpyxl.load_workbook(path).worksheets[LAST].iter_rows(values_only=True))


def calamine_one(path):
    from python_calamine import CalamineWorkbook

    return count_rows(CalamineWorkbook.from_path(path).get_sheet_by_index(LAST).iter_rows())


def pandas_calamine_one(path):
    import pandas as pd

    return count_frame(pd.read_excel(path, sheet_name=LAST, engine="calamine"))


def fastexcel_one(path):
    import fastexcel

    return count_frame(fastexcel.read_excel(path).load_sheet(LAST).to_polars())


SCENARIOS = {
    "all sheets": {
        "hypaxel open_workbook + rows": hypaxel_all,
        "hypaxel iter_records": hypaxel_records_all,
        "hypaxel read_dataframe (pandas)": hypaxel_pandas_all,
        "python-calamine": calamine_all,
        "openpyxl read_only": openpyxl_read_only_all,
        "openpyxl load_workbook (default)": openpyxl_full_all,
        "pandas.read_excel (calamine)": pandas_calamine_all,
        "pandas.read_excel (openpyxl)": pandas_openpyxl_all,
        "fastexcel to_polars": fastexcel_all,
    },
    "one sheet": {
        "hypaxel iter_rows": hypaxel_one,
        "python-calamine": calamine_one,
        "openpyxl read_only": openpyxl_read_only_one,
        "openpyxl load_workbook (default)": openpyxl_full_one,
        "pandas.read_excel (calamine)": pandas_calamine_one,
        "fastexcel to_polars": fastexcel_one,
    },
}

IMPORTS = {
    "hypaxel": ["hypaxel"],
    "openpyxl": ["openpyxl"],
    "calamine": ["python_calamine"],
    "pandas": ["pandas"],
    "fastexcel": ["fastexcel", "polars", "pyarrow"],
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


def child(scenario: str, name: str, path: str) -> None:
    import importlib

    for key, modules in IMPORTS.items():
        if key in name:
            for module in modules:
                importlib.import_module(module)
    started = time.perf_counter()
    cells = SCENARIOS[scenario][name](path)
    elapsed = time.perf_counter() - started
    peak_bytes = peak_rss_bytes()
    print(f"{elapsed}\t{peak_bytes}\t{cells}")


def version(module: str) -> str:
    from importlib.metadata import PackageNotFoundError, version as v

    try:
        return v(module)
    except PackageNotFoundError:
        return "-"


def option(flag: str):
    if flag in sys.argv:
        return sys.argv[sys.argv.index(flag) + 1]
    return None


def run(path: str, timeout: float) -> None:
    for scenario, readers in SCENARIOS.items():
        print(f"\n{scenario}")
        print(f"{'reader':34} {'seconds':>8} {'peak RSS':>11} {'cells':>12}")
        for name in readers:
            try:
                out = subprocess.run(
                    [sys.executable, __file__, "--child", scenario, name, path],
                    capture_output=True, text=True, timeout=timeout,
                )
            except subprocess.TimeoutExpired:
                print(f"{name:34} {'timeout':>8} (> {timeout:.0f} s)", flush=True)
                continue
            if out.returncode != 0:
                print(f"{name:34} failed: {out.stderr.strip().splitlines()[-1] if out.stderr else out.returncode}", flush=True)
                continue
            seconds, peak, cells = out.stdout.split()
            print(f"{name:34} {float(seconds):8.2f} {int(peak) / 1e6:8,.0f} MB {int(cells):12,}", flush=True)


def main() -> None:
    if len(sys.argv) > 1 and sys.argv[1] == "--child":
        child(sys.argv[2], sys.argv[3], sys.argv[4])
        return
    values = {option("--keep"), option("--timeout")}
    args = [a for a in sys.argv[1:] if not a.startswith("--") and a not in values]
    scale = float(args[0]) if args else 1.0
    timeout = float(option("--timeout") or 900)
    keep = option("--keep")

    with tempfile.TemporaryDirectory() as tmp:
        path = keep or os.path.join(tmp, "import.xlsx")
        if not (keep and os.path.exists(keep)):
            generate(path, scale)
        cells = sum((shape(r, c, scale)[0] + 1) * c for _, r, c in SHEETS)
        print(f"{len(SHEETS)} sheets, {cells:,} cells, {os.path.getsize(path) / 1e6:.1f} MB, shared strings")
        for name, rows, cols in SHEETS:
            print(f"  {name:10} {shape(rows, cols, scale)[0]:>9,} rows x {cols} columns")
        print(f"Python {platform.python_version()}, {platform.machine()}, " + ", ".join(
            f"{m} {version(m)}" for m in ("hypaxel", "openpyxl", "python-calamine", "fastexcel", "pandas", "polars")
        ))
        run(path, timeout)


if __name__ == "__main__":
    main()
