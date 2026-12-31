#!/usr/bin/env python3
"""Re-runs every published benchmark and logs the output, for updating the results files.

Run it on the machine the published figures come from, otherwise idle, from a clean checkout of
the commit to measure:

    python3 benchmarks/remeasure.py                   # every implementation
    python3 benchmarks/remeasure.py rust go           # some of them
    python3 benchmarks/remeasure.py --list            # what runs, and which suites it feeds

Everything goes to benchmarks/runs/<time>-<commit>/ (not committed): environment.txt with the
commit, hardware, load and the versions of runtimes and compared libraries, one log per
implementation, and summary.md, which lists for every suite the log lines its figures come from.
The script does not edit the results files: copy the figures into the JSON files and README
tables, set each suite's `commit`, `environment` and `versions`, and run
scripts/check_benchmarks.py.

Where a suite's method takes a median or the best of several processes and the benchmark code
does not do that itself, the script runs each case in its own process under /usr/bin/time and
prints the median and best time and peak RSS. Needs Python 3.9+, /usr/bin/time and the toolchains
of the implementations it runs; PHP needs 8.4 for the pinned competitors.
"""

from __future__ import annotations

import argparse
import datetime
import os
import platform
import shlex
import shutil
import statistics
import subprocess
import sys
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import TextIO

ROOT = Path(__file__).resolve().parent.parent
MAC = sys.platform == "darwin"


@dataclass
class Shell:
    """A command whose output holds the figures (or a setup step when suites is empty)."""

    cwd: str
    command: str
    suites: list[str] = field(default_factory=list)


@dataclass
class Measure:
    """One case run `runs` times, each in its own process under /usr/bin/time."""

    cwd: str
    label: str
    argv: list[str]
    suites: list[str]
    runs: int = 3


TMP = "{tmp}"  # replaced with the run's scratch directory
RUST_BIN = "target/release/examples"
DOTNET_DIR = "dotnet/benchmarks/Hypaxel.Benchmarks"
DOTNET_DLL = "bin/Release/net10.0/Hypaxel.Benchmarks.dll"
TFMS = ["net8.0", "net9.0", "net10.0", "net11.0"]
VENV = ".remeasure-venv"


def rust_steps() -> list:
    steps: list = [
        Shell("rust", "cargo bench -p hypaxel", ["rust"]),
        Shell("rust", "HYPAXEL_QUICK=1000000 cargo bench -p hypaxel", ["rust"]),
        Shell("rust", "cargo build --release -p hypaxel --example write_bench --example read_bench"),
    ]
    for case in ["baseline", "hypaxel", "hypaxel-serde", "hypaxel-shared", "hypaxel-level6",
                 "rust_xlsxwriter-constant-memory", "rust_xlsxwriter"]:
        steps.append(Measure("rust", f"write {case}, 1M rows", [f"{RUST_BIN}/write_bench", case, "1000000", f"{TMP}/rust-out.xlsx"], ["rust-write-memory"]))
    for storage, suite in [("inline", "rust-read"), ("shared", "rust-read-shared")]:
        steps.append(Shell("rust", f"{RUST_BIN}/read_bench generate {TMP}/rust-{storage}.xlsx 1000000 {storage}"))
        for reader in ["hypaxel", "calamine-stream", "calamine"]:
            steps.append(Measure("rust", f"read {reader}, {storage}", [f"{RUST_BIN}/read_bench", reader, f"{TMP}/rust-{storage}.xlsx"], [suite]))
    steps.append(Shell("rust", f"{RUST_BIN}/read_bench generate-merges {TMP}/rust-merged.xlsx 1000000"))
    for reader in ["hypaxel-merges", "hypaxel", "calamine-merges", "calamine-stream"]:
        steps.append(Measure("rust", f"merged {reader}", [f"{RUST_BIN}/read_bench", reader, f"{TMP}/rust-merged.xlsx"], ["rust-read-merged-ranges"]))
    return steps


def python_steps() -> list:
    python = f"{VENV}/bin/python"
    create = f"uv venv --clear {VENV}" if shutil.which("uv") else f"{shlex.quote(sys.executable)} -m venv --clear {VENV}"
    install = f"uv pip install --python {python}" if shutil.which("uv") else f"{python} -m pip install --quiet"
    return [
        Shell("python", create),
        Shell("python", f"{install} maturin"),
        Shell("python", f"VIRTUAL_ENV={VENV} {VENV}/bin/maturin develop --release"),
        Shell("python", f"{install} -r benchmarks/requirements.txt"),
        Shell("python", f"{python} benchmarks/bench.py 100000", ["python"]),
        Shell("python", f"{python} benchmarks/bench.py 1000000", ["python-1m"]),
        Shell("python", f"{python} benchmarks/read_bench.py 100000", ["python-read"]),
        Shell("python", f"{python} benchmarks/read_bench.py 1000000", ["python-read-1m"]),
        Shell("python", f"{python} benchmarks/multisheet_read_bench.py 1.0", ["python-read-multisheet", "python-read-multisheet-one"]),
        Shell("python", f"{python} benchmarks/merged_bench.py 1000000", ["python-read-merged-ranges"]),
    ]


def node_steps() -> list:
    return [
        Shell("node", "npm ci --no-audit --no-fund"),
        Shell("node", "npm run build"),
        Shell("node", "node benchmarks/bench.mjs 100000", ["nodejs"]),
        Shell("node", "node benchmarks/bench.mjs 1000000", ["nodejs"]),
        Shell("node", "node benchmarks/read_bench.mjs 100000", ["nodejs-read"]),
        Shell("node", "node benchmarks/read_bench.mjs 1000000", ["nodejs-read"]),
        Shell("node", "node benchmarks/merged_bench.mjs 1000000", ["nodejs-read-merged-ranges"]),
        Shell("node", "node benchmarks/browser/run.mjs 100000", ["nodejs-browser-chrome"]),
        Shell("node", "node benchmarks/browser/run.mjs 300000", ["nodejs-browser-chrome"]),
    ]


def dotnet_steps() -> list:
    steps: list = []
    for tfm in TFMS:
        steps.append(Shell(DOTNET_DIR, f"dotnet run -c Release -f {tfm} -- --filter '*WriteBenchmarks*' --job short --inProcess",
                           ["dotnet-100k-time", "dotnet-100k-alloc"]))
    for tfm in TFMS:
        steps.append(Shell(DOTNET_DIR, f"dotnet run -c Release -f {tfm} -- --quick 1000000", ["dotnet-1m"]))
    for tfm in TFMS:
        suites = ["dotnet-read-1m-time"] + (["dotnet-read-1m-memory", "dotnet-read-background"] if tfm == "net10.0" else [])
        steps.append(Shell(DOTNET_DIR, f"dotnet run -c Release -f {tfm} -- --read-quick 1000000", suites))
    steps.append(Shell(DOTNET_DIR, "dotnet run -c Release -f net10.0 -- --merged-quick 1000000", ["dotnet-read-merged-ranges"]))
    steps.append(Shell(DOTNET_DIR, "dotnet build -c Release -f net10.0"))
    for storage in ["inline", "shared"]:
        for reader in ["Hypaxel (typed", "Hypaxel (ExcelValue)", "Hypaxel (background", "Sylvan", "ExcelDataReader", "MiniExcel"]:
            steps.append(Measure(DOTNET_DIR, f"read {reader}, {storage}", ["dotnet", DOTNET_DLL, "--read-quick", "1000000", reader, storage],
                                 ["dotnet-read-1m-memory"], runs=1))
    for rows in ["100000", "1000000"]:
        for case in ["baseline", "hypaxel", "hypaxel-addrow", "hypaxel-objects", "hypaxel-shared", "spreadcheetah", "closedxml"]:
            steps.append(Measure(DOTNET_DIR, f"write-rss {case}, {rows} rows", ["dotnet", DOTNET_DLL, "--write-rss", case, rows, f"{TMP}/dotnet-out.xlsx"],
                                 ["dotnet-write-rss"]))
    return steps


def go_steps() -> list:
    return [
        Shell("go/tests", "go test -run '^$' -bench Write -benchmem", ["go"]),
        Shell("go/tests", "go test -run '^$' -bench Write -benchmem -rows 1000000 -benchtime 3x", ["go"]),
        Shell("go/tests", "go run ./cmd/bench", ["go"]),
        Shell("go/tests", "go run ./cmd/bench 1000000", ["go"]),
        Shell("go/tests", "go test -run '^$' -bench Read -benchmem", ["go-read"]),
        Shell("go/tests", "go run ./cmd/bench read 1000000", ["go-read"]),
        Shell("go/tests", "go test -run '^$' -bench MergedRanges -benchmem", ["go-read-merged-ranges"]),
        Shell("go/tests", "go run ./cmd/bench merged 1000000", ["go-read-merged-ranges"]),
    ]


def java_steps() -> list:
    return [
        Shell("java", "./mvnw -B -q -DskipTests install"),
        Shell("java", "./mvnw -B -q -f benchmarks/pom.xml package"),
        Shell("java", "java -jar benchmarks/target/benchmarks.jar jmh WriteBenchmark -prof gc", ["java-100k"]),
        Shell("java", "./benchmarks/run.sh 1000000", ["java-1m"]),
        Shell("java", "./benchmarks/read.sh 1000000", ["java-read-1m-inline", "java-read-1m-shared"]),
        Shell("java", "./benchmarks/merged.sh 1000000", ["java-read-merged-ranges"]),
    ]


def php_steps() -> list:
    return [
        Shell("php", "composer install --no-interaction --no-progress"),
        Shell("php", "composer install -d benchmarks --no-interaction --no-progress"),
        Shell("php", "php benchmarks/bench.php 100000", ["php"]),
        Shell("php", "php benchmarks/bench.php 1000000", ["php"]),
        Shell("php", "php benchmarks/bench.php 100000 --jit", ["php-jit"]),
    ]


IMPLEMENTATIONS = {
    "rust": rust_steps, "python": python_steps, "node": node_steps, "dotnet": dotnet_steps,
    "go": go_steps, "java": java_steps, "php": php_steps,
}
LANGUAGE = {"rust": "rust", "python": "python", "node": "nodejs", "dotnet": "dotnet", "go": "go", "java": "java", "php": "php"}

# Commands whose output records the versions of runtimes and compared libraries.
VERSIONS = {
    "rust": ["cd rust && rustc --version", "cargo tree -p hypaxel -e normal,dev --depth 1 --manifest-path rust/Cargo.toml | grep -E 'calamine|rust_xlsxwriter|criterion'"],
    "python": [f"python/{VENV}/bin/python --version", f"python/{VENV}/bin/python -m pip freeze 2>/dev/null || uv pip freeze --python python/{VENV}/bin/python"],
    "node": ["node --version", "npm ls --prefix node --depth=0", "google-chrome --version 2>/dev/null || '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome' --version 2>/dev/null || echo 'Chrome: not found (set CHROME_PATH)'"],
    "dotnet": ["dotnet --list-sdks", "dotnet --list-runtimes", f"grep -h PackageReference {DOTNET_DIR}/*.csproj"],
    "go": ["cd go/tests && go version", "cd go/tests && go list -m all | grep -E 'excelize|xlsxreader|tealeg'"],
    "java": ["java -version 2>&1", "grep -E '<(poi|fastexcel|jmh)\\.version>' java/benchmarks/pom.xml"],
    "php": ["php --version", "composer show -d php/benchmarks 2>/dev/null | grep -E 'openspout|phpspreadsheet'"],
}


def shell_output(command: str) -> str:
    result = subprocess.run(command, shell=True, cwd=ROOT, capture_output=True, text=True, check=False)
    return (result.stdout + result.stderr).strip()


def hardware() -> list[str]:
    if MAC:
        return [
            "cpu: " + shell_output("sysctl -n machdep.cpu.brand_string"),
            "cores: " + shell_output("sysctl -n hw.ncpu"),
            "memory: " + f"{int(shell_output('sysctl -n hw.memsize') or 0) / 2**30:.0f} GB",
            "os: " + shell_output("sw_vers -productName") + " " + shell_output("sw_vers -productVersion"),
        ]
    model = shell_output("grep -m1 'model name' /proc/cpuinfo | cut -d: -f2")
    memory = shell_output("grep MemTotal /proc/meminfo | awk '{print $2}'") or "0"
    return [f"cpu: {model.strip()}", f"cores: {os.cpu_count()}", f"memory: {int(memory) / 2**20:.0f} GB", f"os: {platform.platform()}"]


def load() -> float:
    return os.getloadavg()[0]


def measure_once(cwd: Path, argv: list[str], scratch: Path) -> tuple[float, float, str]:
    """Returns elapsed seconds, peak RSS in MB and the standard output of one run under /usr/bin/time."""
    report = scratch / "time.txt"
    command = ["/usr/bin/time", "-l", *argv] if MAC else ["/usr/bin/time", "-f", "%e %M", "-o", str(report), *argv]
    started = time.perf_counter()
    result = subprocess.run(command, cwd=cwd, capture_output=True, text=True, check=False)
    elapsed = time.perf_counter() - started
    if result.returncode != 0:
        raise RuntimeError(f"exit {result.returncode}\n{(result.stdout + result.stderr).strip()}")
    if MAC:
        line = next(line for line in result.stderr.splitlines() if "maximum resident set size" in line)
        peak = int(line.split()[0]) / 2**20
    else:
        peak = int(report.read_text().split()[-1]) / 1024
    return elapsed, peak, result.stdout.strip()


def run_step(step, log: TextIO, scratch: Path, summary: dict[str, list[str]], log_name: str) -> bool:
    def write(text: str) -> None:
        log.write(text + "\n")
        log.flush()
        print(text, flush=True)

    if isinstance(step, Shell):
        command = step.command.replace(TMP, str(scratch))
        write(f"\n$ cd {step.cwd} && {command}    # load {load():.2f}")
        process = subprocess.Popen(command, shell=True, cwd=ROOT / step.cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        assert process.stdout is not None
        for line in process.stdout:
            log.write(line)
            sys.stdout.write(line)
        log.flush()
        ok = process.wait() == 0
        if not ok:
            write(f"!! failed with exit {process.returncode}")
        for suite in step.suites:
            summary.setdefault(suite, []).append(f"{log_name}: `{command}`" + ("" if ok else " **(failed)**"))
        return ok

    argv = [arg.replace(TMP, str(scratch)) for arg in step.argv]
    write(f"\n$ cd {step.cwd} && {shlex.join(argv)}    # {step.runs} runs, load {load():.2f}")
    times, peaks = [], []
    try:
        for index in range(step.runs):
            elapsed, peak, output = measure_once(ROOT / step.cwd, argv, scratch)
            times.append(elapsed)
            peaks.append(peak)
            if output and index == 0:
                write(output)
            write(f"run {index + 1}: {elapsed:.3f} s, peak RSS {peak:.1f} MB")
    except (RuntimeError, OSError) as error:
        write(f"!! failed: {error}")
        for suite in step.suites:
            summary.setdefault(suite, []).append(f"{log_name}: {step.label} **(failed)**")
        return False
    result = (f"{step.label}: median {statistics.median(times):.3f} s, best {min(times):.3f} s; "
              f"peak RSS median {statistics.median(peaks):.1f} MB, best {min(peaks):.1f} MB")
    write("=> " + result)
    for suite in step.suites:
        summary.setdefault(suite, []).append(f"{log_name}: {result}")
    return True


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("implementations", nargs="*", choices=[[]] + sorted(IMPLEMENTATIONS), metavar="implementation",
                        help=f"default: all ({', '.join(IMPLEMENTATIONS)})")
    parser.add_argument("--list", action="store_true", help="print the steps and exit")
    parser.add_argument("--allow-dirty", action="store_true", help="measure a checkout with uncommitted changes")
    parser.add_argument("--max-load", type=float, default=1.5, help="warn when the 1-minute load average is above this")
    args = parser.parse_args()
    chosen = args.implementations or list(IMPLEMENTATIONS)

    if args.list:
        for name in chosen:
            print(f"## {name}")
            for step in IMPLEMENTATIONS[name]():
                what = step.command if isinstance(step, Shell) else f"{shlex.join(step.argv)}  ({step.runs} runs under /usr/bin/time)"
                print(f"  {step.cwd}$ {what}" + (f"    -> {', '.join(step.suites)}" if step.suites else ""))
        return 0

    if not Path("/usr/bin/time").exists():
        print("/usr/bin/time is missing (on Debian and Ubuntu: apt-get install time)", file=sys.stderr)
        return 2
    dirty = shell_output("git status --porcelain --untracked-files=no")
    if dirty and not args.allow_dirty:
        print("The checkout has uncommitted changes; commit them or pass --allow-dirty.\n" + dirty, file=sys.stderr)
        return 2
    commit = shell_output("git rev-parse HEAD")
    stamp = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%MZ")
    out = ROOT / "benchmarks" / "runs" / f"{stamp}-{commit[:7]}"
    scratch = out / "tmp"
    scratch.mkdir(parents=True)

    environment = [f"commit: {commit}" + (" (with uncommitted changes)" if dirty else ""), f"date: {stamp}", *hardware(),
                   f"load average at start: {load():.2f}"]
    if load() > args.max_load:
        print(f"warning: load average {load():.2f} is above {args.max_load}; published figures need an idle machine", file=sys.stderr)
    for name in chosen:
        environment.append(f"\n## {name}")
        environment += [f"$ {command}\n{shell_output(command)}" for command in VERSIONS[name]]
    (out / "environment.txt").write_text("\n".join(environment) + "\n")

    summary: dict[str, list[str]] = {}
    failed: list[str] = []
    for name in chosen:
        log_name = f"{name}.log"
        with open(out / log_name, "w", encoding="utf-8") as log:
            log.write(f"# {name} at {commit}\n")
            for step in IMPLEMENTATIONS[name]():
                if not run_step(step, log, scratch, summary, log_name):
                    failed.append(f"{name}: {step.command if isinstance(step, Shell) else step.label}")
                    if isinstance(step, Shell) and not step.suites:
                        break  # a failed setup step: the rest would fail too
        # Version lines that only exist once the implementation is built (the Python venv).
        if name == "python":
            with open(out / "environment.txt", "a", encoding="utf-8") as file:
                file.write("\n## python, after the build\n" + "\n".join(f"$ {c}\n{shell_output(c)}" for c in VERSIONS["python"]) + "\n")
    shutil.rmtree(scratch, ignore_errors=True)

    lines = [f"# Re-measurement at {commit}", "", f"Environment: environment.txt. Load average at the end: {load():.2f}.", ""]
    for path in sorted(ROOT.glob("*/benchmarks/results/*.json")):
        suite_id = path.stem
        sources = summary.get(suite_id)
        if sources is None:
            continue
        lines.append(f"## {suite_id} ({path.relative_to(ROOT)})")
        lines += [f"- {source}" for source in sources]
        lines.append("")
    if failed:
        lines += ["## Failed steps", *[f"- {item}" for item in failed], ""]
    lines += [
        "## Next",
        "",
        f"1. Copy the figures into each results file, with `\"commit\": \"{commit}\"`, the `environment` and the `versions` from environment.txt.",
        "2. Update the README tables, ratios and text, and benchmarks/highlights.json.",
        "3. Run `python3 scripts/check_benchmarks.py`: no problems, and no stale warnings for the suites you updated.",
    ]
    (out / "summary.md").write_text("\n".join(lines) + "\n")
    print(f"\nLogs and summary in {out.relative_to(ROOT)}" + (f"; {len(failed)} steps failed" if failed else ""))
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
