#!/usr/bin/env python3
"""Compares Hypaxel's own benchmark cases between two checkouts on the same machine.

Builds one implementation in a base checkout (usually the latest release) and a head checkout
(usually main), then runs each case in a fresh process several times, alternating base and head,
and compares the median wall-clock time and the median peak resident memory of the process.

The figures come from whatever machine runs this, such as a shared CI runner: they detect
regressions and are never published. Each checkout runs its own benchmark code, so a case that
does not exist or fails in the base checkout is skipped rather than reported.

Usage:
    python3 scripts/bench_regression.py IMPLEMENTATION --base DIR --head DIR [--rows N] [--rounds N]

IMPLEMENTATION is one of: rust, go, java, dotnet, node, python, php. Needs /usr/bin/time (GNU time
on Linux, the system one on macOS). Exits with 1 when head is slower or uses more memory than the
thresholds allow, 2 when a case fails in head.
"""

from __future__ import annotations

import argparse
import os
import shlex
import statistics
import subprocess
import sys
import tempfile
import time
import zipfile
from dataclasses import dataclass
from pathlib import Path
from xml.sax.saxutils import escape


@dataclass
class Implementation:
    build: list[tuple[str, str]]  # (working directory relative to the checkout, shell command)
    cases: dict[str, list[str]]  # case name -> argv; {rows}, {out} and {input} are replaced


PY_WRITE = (
    "import sys; sys.path.insert(0, 'python/benchmarks'); import bench; "
    "bench.run_hypaxel_stream(bench.data({rows}))"
)

IMPLEMENTATIONS = {
    "rust": Implementation(
        build=[("rust", "cargo build --release -p hypaxel --example write_bench --example read_bench")],
        cases={
            "write": ["rust/target/release/examples/write_bench", "hypaxel", "{rows}", "{out}"],
            "read": ["rust/target/release/examples/read_bench", "hypaxel", "{input}"],
        },
    ),
    "go": Implementation(
        build=[("go/tests", "go build -o bench-regression ./cmd/bench")],
        cases={
            "write": ["go/tests/bench-regression", "--case", "0", "{rows}"],
            "read": ["go/tests/bench-regression", "--read-case", "0", "{input}"],
        },
    ),
    "java": Implementation(
        # The benchmarks jar is shaded, so it keeps this checkout's library after the next install.
        build=[("java", "./mvnw -B -q -DskipTests install"), ("java", "./mvnw -B -q -f benchmarks/pom.xml package")],
        cases={
            "write": ["java", "-jar", "java/benchmarks/target/benchmarks.jar", "once", "HYPAXEL_TYPED", "{rows}"],
            "read": ["java", "-jar", "java/benchmarks/target/benchmarks.jar", "read", "HYPAXEL", "{input}"],
        },
    ),
    "dotnet": Implementation(
        build=[("dotnet/benchmarks/Hypaxel.Benchmarks", "dotnet build -c Release -f net10.0")],
        cases={
            "write": [
                "dotnet", "dotnet/benchmarks/Hypaxel.Benchmarks/bin/Release/net10.0/Hypaxel.Benchmarks.dll",
                "--write-rss", "hypaxel", "{rows}", "{out}",
            ],
        },
    ),
    "node": Implementation(
        build=[
            ("node", "npm ci --no-audit --no-fund"),
            # wasm-bindgen must match the version in this checkout's Cargo.lock.
            ("node", 'v=$(grep -A1 \'name = "wasm-bindgen"$\' Cargo.lock | sed -n \'s/^version = "\\(.*\\)"/\\1/p\'); '
                     'if [ "$(wasm-bindgen --version 2>/dev/null | cut -d" " -f2)" != "$v" ]; then '
                     'cargo install -q wasm-bindgen-cli --version "$v" --locked --root .wasm-bindgen; fi'),
            ("node", 'PATH="$PWD/.wasm-bindgen/bin:$PATH" npm run build'),
        ],
        cases={
            "write": ["node", "node/benchmarks/bench.mjs", "--case", "hypaxel, arrays to buffer", "{rows}"],
            "read": ["node", "node/benchmarks/read_bench.mjs", "--case", "hypaxel, rows (sync)", "{input}"],
        },
    ),
    "python": Implementation(
        build=[
            ("python", f"{shlex.quote(sys.executable)} -m venv --clear .bench-regression"),
            ("python", ".bench-regression/bin/pip install --quiet ."),
        ],
        cases={
            "write": ["python/.bench-regression/bin/python", "-c", PY_WRITE],
            "read": ["python/.bench-regression/bin/python", "python/benchmarks/read_bench.py", "--child", "hypaxel iter_rows", "{input}"],
        },
    ),
    "php": Implementation(
        build=[("php", "composer install --no-interaction --no-progress")],
        cases={
            "write": ["php", "-d", "opcache.enable_cli=0", "php/benchmarks/bench.php", "--case=Hypaxel, rows", "{rows}"],
        },
    ),
}


def column(index: int) -> str:
    return "ABCDEFGHIJ"[index]


def write_input(path: Path, rows: int) -> None:
    """Writes the shared 10-column workload with shared strings, independently of Hypaxel."""
    strings: dict[str, int] = {}

    def shared(text: str) -> str:
        return str(strings.setdefault(text, len(strings)))

    categories = ["Hardware", "Software", "Services", "Consulting", "Support", "Training"]
    header = ["id", "customer", "category", "price", "amount", "created", "active", "quantity", "comment", "ratio"]
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=1) as archive:
        with archive.open("xl/worksheets/sheet1.xml", "w", force_zip64=True) as sheet:
            sheet.write(
                b'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
                b'<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>'
            )
            cells = "".join(f'<c r="{column(i)}1" t="s"><v>{shared(name)}</v></c>' for i, name in enumerate(header))
            sheet.write(f'<row r="1">{cells}</row>'.encode())
            for i in range(rows):
                r = i + 2
                values = (
                    f'<c r="A{r}"><v>{i}</v></c>'
                    f'<c r="B{r}" t="s"><v>{shared(f"Customer {i % 5000}")}</v></c>'
                    f'<c r="C{r}" t="s"><v>{shared(categories[i % 6])}</v></c>'
                    f'<c r="D{r}"><v>{i * 1.25!r}</v></c>'
                    f'<c r="E{r}"><v>{i * 0.01!r}</v></c>'
                    f'<c r="F{r}" s="1"><v>{45292 + i / 1440!r}</v></c>'
                    f'<c r="G{r}" t="b"><v>{1 if i % 2 == 0 else 0}</v></c>'
                    f'<c r="H{r}"><v>{i * 3}</v></c>'
                    f'<c r="I{r}" t="s"><v>{shared(f"Unique comment #{i}")}</v></c>'
                    f'<c r="J{r}"><v>{i / 7!r}</v></c>'
                )
                sheet.write(f'<row r="{r}">{values}</row>'.encode())
            sheet.write(b"</sheetData></worksheet>")
        with archive.open("xl/sharedStrings.xml", "w", force_zip64=True) as table:
            table.write(
                f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
                f'<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="{len(strings)}"'
                f' uniqueCount="{len(strings)}">'.encode()
            )
            for text in strings:
                table.write(f"<si><t>{escape(text)}</t></si>".encode())
            table.write(b"</sst>")
        main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
        rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
        archive.writestr(
            "xl/styles.xml",
            f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n<styleSheet xmlns="{main}">'
            '<fonts count="1"><font/></fonts><fills count="1"><fill/></fills><borders count="1"><border/></borders>'
            '<cellStyleXfs count="1"><xf/></cellStyleXfs>'
            '<cellXfs count="2"><xf/><xf numFmtId="22" applyNumberFormat="1"/></cellXfs></styleSheet>',
        )
        archive.writestr(
            "xl/workbook.xml",
            f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n<workbook xmlns="{main}" xmlns:r="{rel}">'
            '<sheets><sheet name="Data" sheetId="1" r:id="rId1"/></sheets></workbook>',
        )
        package = "http://schemas.openxmlformats.org/package/2006/relationships"
        archive.writestr(
            "xl/_rels/workbook.xml.rels",
            f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n<Relationships xmlns="{package}">'
            f'<Relationship Id="rId1" Type="{rel}/worksheet" Target="worksheets/sheet1.xml"/>'
            f'<Relationship Id="rId2" Type="{rel}/sharedStrings" Target="sharedStrings.xml"/>'
            f'<Relationship Id="rId3" Type="{rel}/styles" Target="styles.xml"/></Relationships>',
        )
        archive.writestr(
            "_rels/.rels",
            f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n<Relationships xmlns="{package}">'
            f'<Relationship Id="rId1" Type="{rel}/officeDocument" Target="xl/workbook.xml"/></Relationships>',
        )
        ml = "application/vnd.openxmlformats-officedocument.spreadsheetml"
        archive.writestr(
            "[Content_Types].xml",
            '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n'
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
            '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
            '<Default Extension="xml" ContentType="application/xml"/>'
            f'<Override PartName="/xl/workbook.xml" ContentType="{ml}.sheet.main+xml"/>'
            f'<Override PartName="/xl/worksheets/sheet1.xml" ContentType="{ml}.worksheet+xml"/>'
            f'<Override PartName="/xl/sharedStrings.xml" ContentType="{ml}.sharedStrings+xml"/>'
            f'<Override PartName="/xl/styles.xml" ContentType="{ml}.styles+xml"/></Types>',
        )


@dataclass
class Run:
    seconds: float
    peak_mb: float


def run_once(checkout: Path, argv: list[str], scratch: Path) -> Run | str:
    """Runs one case in a fresh process; returns its time and peak RSS, or the error output.

    The peak comes from /usr/bin/time, which forks the case from its own small process: a
    process started from this one would count this one's memory in its peak RSS.
    """
    report = scratch / "time.txt"
    if sys.platform == "darwin":
        command = ["/usr/bin/time", "-l", *argv]
    else:
        command = ["/usr/bin/time", "-f", "%M", "-o", str(report), *argv]
    started = time.perf_counter()
    process = subprocess.run(command, cwd=checkout, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE, check=False)
    elapsed = time.perf_counter() - started
    stderr = process.stderr.decode(errors="replace")
    if process.returncode != 0:
        return f"exit {process.returncode}: " + stderr.strip()[-800:]
    if sys.platform == "darwin":
        # macOS reports bytes: "  123456  maximum resident set size".
        line = next(line for line in stderr.splitlines() if "maximum resident set size" in line)
        peak = int(line.split()[0]) / (1 << 20)
    else:
        peak = int(report.read_text().split()[-1]) / 1024  # kilobytes
    return Run(elapsed, peak)


def build(name: str, checkout: Path) -> None:
    for directory, command in IMPLEMENTATIONS[name].build:
        print(f"[{checkout.name}] {directory}$ {command}", flush=True)
        subprocess.run(command, shell=True, cwd=checkout / directory, check=True)


def describe(checkout: Path) -> str:
    result = subprocess.run(["git", "describe", "--tags", "--always"], cwd=checkout, capture_output=True, text=True, check=False)
    return result.stdout.strip() or checkout.name


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("implementation", choices=sorted(IMPLEMENTATIONS))
    parser.add_argument("--base", type=Path, required=True, help="checkout to compare against, such as the latest release")
    parser.add_argument("--head", type=Path, required=True, help="checkout under test")
    parser.add_argument("--rows", type=int, default=500_000)
    parser.add_argument("--rounds", type=int, default=7, help="runs per case and checkout, after one warm-up")
    parser.add_argument("--time-threshold", type=float, default=0.15, help="allowed slowdown of the median, 0.15 = 15%%")
    parser.add_argument("--memory-threshold", type=float, default=0.20, help="allowed growth of the median peak RSS")
    parser.add_argument("--memory-floor", type=float, default=4.0, help="growth in MB below which memory is never a regression")
    parser.add_argument("--skip-build", action="store_true")
    args = parser.parse_args()

    implementation = IMPLEMENTATIONS[args.implementation]
    base, head = args.base.resolve(), args.head.resolve()
    if not args.skip_build:
        build(args.implementation, base)
        build(args.implementation, head)

    labels = {"base": describe(base), "head": describe(head)}
    lines = [
        f"### {args.implementation}: {labels['head']} against {labels['base']}",
        "",
        f"{args.rows:,} rows, median of {args.rounds} runs per checkout, each in a fresh process. "
        f"Regression: more than {args.time_threshold:.0%} slower, or more than {args.memory_threshold:.0%} and "
        f"{args.memory_floor:g} MB more peak memory.",
        "",
        "| Case | Base time | Head time | Change | Base peak | Head peak | Change | Result |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
    ]
    regressions, failures = 0, 0
    with tempfile.TemporaryDirectory(prefix="hypaxel-regression-") as scratch:
        directory = Path(scratch)
        input_path = directory / "input.xlsx"
        if any("{input}" in arg for argv in implementation.cases.values() for arg in argv):
            write_input(input_path, args.rows)
        for case, template in implementation.cases.items():
            runs: dict[str, list[Run]] = {"base": [], "head": []}
            error: dict[str, str] = {}
            checkouts = {"base": base, "head": head}
            # One warm-up each, then alternate the order every round so that drift hits both alike.
            order = [("base", "head") if i % 2 == 0 else ("head", "base") for i in range(args.rounds + 1)]
            for round_index, pair in enumerate(order):
                for side in pair:
                    if side in error:
                        continue
                    out = directory / f"{side}-{case}.xlsx"
                    argv = [a.format(rows=args.rows, out=out, input=input_path) for a in template]
                    result = run_once(checkouts[side], argv, directory)
                    if isinstance(result, str):
                        error[side] = result
                    elif round_index > 0:
                        runs[side].append(result)
                    out.unlink(missing_ok=True)
                if error:
                    break
            if "head" in error:
                failures += 1
                lines.append(f"| {case} | | | | | | | **fails in head** |")
                print(f"{case} fails in head: {error['head']}", file=sys.stderr)
                continue
            if "base" in error:
                lines.append(f"| {case} | | | | | | | skipped: fails in base |")
                print(f"{case} fails in base, skipped: {error['base']}", file=sys.stderr)
                continue
            seconds = {side: statistics.median(r.seconds for r in runs[side]) for side in runs}
            peak = {side: statistics.median(r.peak_mb for r in runs[side]) for side in runs}
            time_change = seconds["head"] / seconds["base"] - 1
            memory_change = peak["head"] / peak["base"] - 1
            slower = time_change > args.time_threshold
            bigger = memory_change > args.memory_threshold and peak["head"] - peak["base"] > args.memory_floor
            result = "**regression**" if slower or bigger else "ok"
            regressions += slower or bigger
            lines.append(
                f"| {case} | {seconds['base']:.3f} s | {seconds['head']:.3f} s | {time_change:+.1%} "
                f"| {peak['base']:.1f} MB | {peak['head']:.1f} MB | {memory_change:+.1%} | {result} |"
            )

    report = "\n".join(lines) + "\n"
    print(report)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as file:
            file.write(report + "\n")
    if failures:
        return 2
    return 1 if regressions else 0


if __name__ == "__main__":
    sys.exit(main())
