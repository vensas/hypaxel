package tests

import (
	"strconv"
	"testing"
)

func TestMergedRangeReadersAgreeOnTheWorkload(t *testing.T) {
	const count = 20_000
	path, err := WriteMergedInput(t.TempDir(), count)
	check(t, err)
	for _, c := range MergedCases {
		got, err := c.Run(path)
		if err != nil {
			t.Errorf("%s: %v", c.Name, err)
			continue
		}
		want := MergedRangeCount(count)
		switch c.Name {
		case "Hypaxel, reading every row (Rows.Next)":
			want = count
		case "Inflating the worksheet only (archive/zip)":
			want = 0
		}
		if got != want {
			t.Errorf("%s: got %d, want %d", c.Name, got, want)
		}
	}
}

// BenchmarkMergedRanges reads the merged ranges of the workload, with the first two cells of
// every tenth row merged, against reading every row and inflating the sheet alone.
//
//	go test -bench MergedRanges -benchmem                      # 100,000 rows
//	go test -bench MergedRanges -benchmem -rows 1000000 -benchtime 3x
func BenchmarkMergedRanges(b *testing.B) {
	path, err := WriteMergedInput(b.TempDir(), *rowCount)
	if err != nil {
		b.Fatal(err)
	}
	for _, c := range MergedCases {
		b.Run(c.Name+"/rows="+strconv.Itoa(*rowCount), func(b *testing.B) {
			b.ReportAllocs()
			for b.Loop() {
				if _, err := c.Run(path); err != nil {
					b.Fatal(err)
				}
			}
		})
	}
}
