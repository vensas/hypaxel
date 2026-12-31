// Command bench compares Hypaxel with excelize on the workload shared by all Hypaxel
// implementations. Each case runs in its own process and generates its rows on the fly, so
// the peak resident memory it reports belongs to that case alone. The time includes
// generating the rows; BenchmarkWrite measures writing only.
//
//	go run ./cmd/bench            # 100,000 rows
//	go run ./cmd/bench 1000000    # 1,000,000 rows (skips the in-memory excelize case)
//
// With "read", it writes the workload to temporary files (inline and shared strings, with cell
// references) and reads them with every reader, best of three processes per case, checking
// that all readers return the same values:
//
//	go run ./cmd/bench read 1000000
//
// With "merged", it writes the workload with the first two cells of every tenth row merged and
// reads the merged ranges with Hypaxel and excelize, against reading every row and inflating
// the sheet alone, best of three processes per case:
//
//	go run ./cmd/bench merged 1000000
package main

import (
	"fmt"
	"io"
	"iter"
	"os"
	"os/exec"
	"runtime"
	"strconv"
	"strings"
	"syscall"
	"time"

	hypaxel "github.com/vensas/hypaxel/go"
	"github.com/vensas/hypaxel/go/tests"
)

type benchCase struct {
	name    string
	maxRows int
	run     func(dst io.Writer, rows iter.Seq[tests.Order]) error
}

var cases = []benchCase{
	{"Hypaxel, typed cells", 0, func(dst io.Writer, rows iter.Seq[tests.Order]) error { return tests.HypaxelTyped(dst, rows) }},
	{"Hypaxel, WriteRow", 0, tests.HypaxelRow},
	{"Hypaxel, struct mapping", 0, tests.HypaxelStructs},
	{"Hypaxel, shared strings", 0, func(dst io.Writer, rows iter.Seq[tests.Order]) error {
		return tests.HypaxelTyped(dst, rows, hypaxel.WithSharedStrings(true))
	}},
	{"excelize, StreamWriter", 0, tests.ExcelizeStream},
	{"excelize, in-memory", 200_000, tests.ExcelizeInMemory},
}

type counter struct{ n int64 }

func (c *counter) Write(p []byte) (int, error) {
	c.n += int64(len(p))
	return len(p), nil
}

// peakRSS returns the peak resident memory of this process in MiB. On Linux, Maxrss also counts
// the memory of the parent process this one was started from, up to the exec; VmHWM covers this
// process only.
func peakRSS() float64 {
	if runtime.GOOS == "linux" {
		if status, err := os.ReadFile("/proc/self/status"); err == nil {
			for _, line := range strings.Split(string(status), "\n") {
				if fields := strings.Fields(line); len(fields) >= 2 && fields[0] == "VmHWM:" {
					if kib, err := strconv.ParseFloat(fields[1], 64); err == nil {
						return kib / 1024
					}
				}
			}
		}
	}
	var usage syscall.Rusage
	if err := syscall.Getrusage(syscall.RUSAGE_SELF, &usage); err != nil {
		return 0
	}
	peak := float64(usage.Maxrss)
	if runtime.GOOS != "darwin" {
		// Linux reports kilobytes, macOS bytes.
		peak *= 1024
	}
	return peak / (1 << 20)
}

func child(index, count int) error {
	var out counter
	started := time.Now()
	if err := cases[index].run(&out, tests.Generate(count)); err != nil {
		return err
	}
	elapsed := time.Since(started)
	fmt.Printf("| %s | %.0f ms | %.0f MB | %.1f MB |\n",
		cases[index].name, float64(elapsed.Microseconds())/1000, peakRSS(), float64(out.n)/(1<<20))
	return nil
}

func readChild(index int, path string) error {
	started := time.Now()
	c, err := tests.ReadCases[index].Run(path)
	if err != nil {
		return err
	}
	fmt.Printf("%d %f %d %d %v %d %d %d\n", time.Since(started).Microseconds(), peakRSS(),
		c.Rows, c.Cells, c.Numbers, c.DateSeconds, c.StringBytes, c.Trues)
	return nil
}

type readResult struct {
	micros int64
	peak   float64
	sum    tests.Checksum
}

func runReadCase(self string, index int, path string) (readResult, error) {
	out, err := exec.Command(self, "--read-case", strconv.Itoa(index), path).Output()
	if err != nil {
		return readResult{}, err
	}
	var r readResult
	c := &r.sum
	_, err = fmt.Sscan(string(out), &r.micros, &r.peak, &c.Rows, &c.Cells, &c.Numbers, &c.DateSeconds, &c.StringBytes, &c.Trues)
	return r, err
}

func runRead(self string, count int) error {
	dir, err := os.MkdirTemp("", "hypaxel-read-bench")
	if err != nil {
		return err
	}
	defer os.RemoveAll(dir)
	modes := []struct {
		name string
		opts []hypaxel.Option
	}{{"inline", nil}, {"shared", []hypaxel.Option{hypaxel.WithSharedStrings(true)}}}
	paths := make([]string, len(modes))
	header := "| Reader |"
	for i, m := range modes {
		if paths[i], err = tests.WriteReadInput(dir, count, m.opts...); err != nil {
			return err
		}
		info, err := os.Stat(paths[i])
		if err != nil {
			return err
		}
		header += fmt.Sprintf(" %s strings (%.1f MB) | Peak RSS |", m.name, float64(info.Size())/(1<<20))
	}
	fmt.Printf("%d rows x 10 columns, %s, %s/%s, best of 3 processes\n\n%s\n| --- | ---: | ---: | ---: | ---: |\n",
		count, runtime.Version(), runtime.GOOS, runtime.GOARCH, header)
	want := make([]tests.Checksum, len(modes))
	for ci, c := range tests.ReadCases {
		line := "| " + c.Name + " |"
		for mi, path := range paths {
			if c.MaxRows > 0 && count > c.MaxRows {
				line += " not run | |"
				continue
			}
			var best readResult
			for run := range 3 {
				r, err := runReadCase(self, ci, path)
				if err != nil {
					return fmt.Errorf("%s: %w", c.Name, err)
				}
				if run == 0 || r.micros < best.micros {
					best = r
				}
			}
			if ci == 0 {
				want[mi] = best.sum
			} else if !c.Matches(best.sum, want[mi]) {
				return fmt.Errorf("%s returned %v, want %v", c.Name, best.sum, want[mi])
			}
			line += fmt.Sprintf(" %.2f s | %.0f MB |", float64(best.micros)/1e6, best.peak)
		}
		fmt.Println(line)
	}
	return nil
}

func cpuSeconds() float64 {
	var usage syscall.Rusage
	if err := syscall.Getrusage(syscall.RUSAGE_SELF, &usage); err != nil {
		return 0
	}
	return time.Duration(usage.Utime.Nano() + usage.Stime.Nano()).Seconds()
}

func mergedChild(index int, path string) error {
	cpu := cpuSeconds()
	var before runtime.MemStats
	runtime.ReadMemStats(&before)
	started := time.Now()
	n, err := tests.MergedCases[index].Run(path)
	if err != nil {
		return err
	}
	elapsed := time.Since(started)
	var after runtime.MemStats
	runtime.ReadMemStats(&after)
	fmt.Printf("%d %f %f %f %d\n", elapsed.Microseconds(), cpuSeconds()-cpu,
		float64(after.TotalAlloc-before.TotalAlloc)/1e6, peakRSS(), n)
	return nil
}

type mergedResult struct {
	micros     int64
	cpu, alloc float64
	peak       float64
	n          int
}

func runMerged(self string, count int) error {
	dir, err := os.MkdirTemp("", "hypaxel-merged-bench")
	if err != nil {
		return err
	}
	defer os.RemoveAll(dir)
	path, err := tests.WriteMergedInput(dir, count)
	if err != nil {
		return err
	}
	info, err := os.Stat(path)
	if err != nil {
		return err
	}
	fmt.Printf("%d rows x 10 columns, %d merged ranges, %.1f MB, %s, %s/%s, GOMAXPROCS %d, best of 3 processes\n\n",
		count, tests.MergedRangeCount(count), float64(info.Size())/(1<<20), runtime.Version(), runtime.GOOS, runtime.GOARCH, runtime.GOMAXPROCS(0))
	fmt.Println("| Case | Time | CPU time | Allocated | Peak RSS | Result |")
	fmt.Println("| --- | ---: | ---: | ---: | ---: | ---: |")
	for i, c := range tests.MergedCases {
		var best mergedResult
		for run := range 3 {
			out, err := exec.Command(self, "--merged-case", strconv.Itoa(i), path).Output()
			if err != nil {
				return fmt.Errorf("%s: %w", c.Name, err)
			}
			var r mergedResult
			if _, err := fmt.Sscan(string(out), &r.micros, &r.cpu, &r.alloc, &r.peak, &r.n); err != nil {
				return fmt.Errorf("%s: %w", c.Name, err)
			}
			if run == 0 || r.micros < best.micros {
				best = r
			}
		}
		fmt.Printf("| %s | %.2f s | %.2f s | %.1f MB | %.0f MB | %d |\n", c.Name, float64(best.micros)/1e6, best.cpu, best.alloc, best.peak, best.n)
	}
	return nil
}

func run() error {
	if len(os.Args) == 4 && os.Args[1] == "--merged-case" {
		index, err := strconv.Atoi(os.Args[2])
		if err != nil || index < 0 || index >= len(tests.MergedCases) {
			return fmt.Errorf("unknown merged case %q", os.Args[2])
		}
		return mergedChild(index, os.Args[3])
	}
	if len(os.Args) == 4 && os.Args[1] == "--read-case" {
		index, err := strconv.Atoi(os.Args[2])
		if err != nil || index < 0 || index >= len(tests.ReadCases) {
			return fmt.Errorf("unknown read case %q", os.Args[2])
		}
		return readChild(index, os.Args[3])
	}
	if len(os.Args) == 4 && os.Args[1] == "--case" {
		index, err := strconv.Atoi(os.Args[2])
		if err != nil || index < 0 || index >= len(cases) {
			return fmt.Errorf("unknown case %q", os.Args[2])
		}
		count, err := strconv.Atoi(os.Args[3])
		if err != nil {
			return err
		}
		return child(index, count)
	}

	args := os.Args[1:]
	mode := ""
	if len(args) > 0 && (args[0] == "read" || args[0] == "merged") {
		mode, args = args[0], args[1:]
	}
	count := 100_000
	if len(args) > 0 {
		var err error
		if count, err = strconv.Atoi(args[0]); err != nil || count < 1 {
			return fmt.Errorf("usage: bench [read|merged] [rows]")
		}
	}
	self, err := os.Executable()
	if err != nil {
		return err
	}
	switch mode {
	case "merged":
		return runMerged(self, count)
	case "read":
		return runRead(self, count)
	}
	fmt.Printf("%d rows x 10 columns, %s, %s/%s\n\n", count, runtime.Version(), runtime.GOOS, runtime.GOARCH)
	fmt.Println("| Case | Time | Peak RSS | File |")
	fmt.Println("| --- | ---: | ---: | ---: |")
	for i, c := range cases {
		if c.maxRows > 0 && count > c.maxRows {
			fmt.Printf("| %s | not run | | |\n", c.name)
			continue
		}
		cmd := exec.Command(self, "--case", strconv.Itoa(i), strconv.Itoa(count))
		cmd.Stdout, cmd.Stderr = os.Stdout, os.Stderr
		if err := cmd.Run(); err != nil {
			return fmt.Errorf("%s: %w", c.name, err)
		}
	}
	return nil
}

func main() {
	if err := run(); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}
