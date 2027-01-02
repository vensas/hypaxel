package tests

import (
	"archive/zip"
	"fmt"
	"io"
	"os"

	"github.com/xuri/excelize/v2"

	hypaxel "github.com/vensas/hypaxel/go"
)

// MergedEvery is the interval of the rows whose first two cells WriteMergedInput merges.
const MergedEvery = 10

// A MergedCase reads the merged ranges of the workload sheet "Data" from a file and returns
// how many it found, or, for the baselines, how many rows it read.
type MergedCase struct {
	Name string
	Run  func(path string) (int, error)
}

var MergedCases = []MergedCase{
	{Name: "Hypaxel, MergedRanges", Run: func(path string) (int, error) { return HypaxelMergedRanges(path) }},
	{Name: "Hypaxel, MergedRanges with WithConcurrentInflate(false)", Run: func(path string) (int, error) {
		return HypaxelMergedRanges(path, hypaxel.WithConcurrentInflate(false))
	}},
	{Name: "Hypaxel, reading every row (Rows.Next)", Run: func(path string) (int, error) {
		c, err := HypaxelRead(path)
		return c.Rows, err
	}},
	{Name: "excelize, GetMergeCells (without values)", Run: ExcelizeMergeCells},
	{Name: "Inflating the worksheet only (archive/zip)", Run: InflateSheet},
}

// WriteMergedInput writes count rows of the workload, as WriteReadInput does, and merges the
// first two cells of every tenth row, starting with row 1.
func WriteMergedInput(dir string, count int) (string, error) {
	f, err := os.CreateTemp(dir, "merged-*.xlsx")
	if err != nil {
		return "", err
	}
	defer f.Close()
	w := hypaxel.NewWriter(f, hypaxel.WithCellReferences(true))
	s, err := w.AddSheet("Data")
	if err != nil {
		return "", err
	}
	for row := 1; row <= count; row += MergedEvery {
		if err := s.MergeCells(row, 1, row, 2); err != nil {
			return "", err
		}
	}
	if err := writeOrders(s, Generate(count)); err != nil {
		return "", err
	}
	if err := w.Close(); err != nil {
		return "", err
	}
	return f.Name(), f.Close()
}

// MergedRangeCount is the number of ranges WriteMergedInput merges in count rows.
func MergedRangeCount(count int) int {
	return (count + MergedEvery - 1) / MergedEvery
}

// HypaxelMergedRanges reads the merged ranges with Reader.MergedRanges.
func HypaxelMergedRanges(path string, opts ...hypaxel.ReadOption) (int, error) {
	r, err := hypaxel.OpenReader(path, opts...)
	if err != nil {
		return 0, err
	}
	defer r.Close()
	ranges, err := r.MergedRanges("Data")
	if err != nil {
		return 0, err
	}
	for i, m := range ranges {
		if want := 1 + i*MergedEvery; m != (hypaxel.MergedRange{FirstRow: want, FirstColumn: 1, LastRow: want, LastColumn: 2}) {
			return 0, fmt.Errorf("range %d is %+v", i, m)
		}
	}
	return len(ranges), nil
}

// ExcelizeMergeCells reads the merged ranges with excelize's GetMergeCells, without the
// values of their first cells.
func ExcelizeMergeCells(path string) (int, error) {
	f, err := excelize.OpenFile(path)
	if err != nil {
		return 0, err
	}
	defer f.Close()
	merges, err := f.GetMergeCells("Data", true)
	if err != nil {
		return 0, err
	}
	for i := range merges {
		row := 1 + i*MergedEvery
		if got, want := merges[i].GetStartAxis()+":"+merges[i].GetEndAxis(), fmt.Sprintf("A%d:B%d", row, row); got != want {
			return 0, fmt.Errorf("range %d is %s, want %s", i, got, want)
		}
	}
	return len(merges), nil
}

// InflateSheet decompresses the worksheet part without parsing it: the floor for any pass
// over it. It returns 0.
func InflateSheet(path string) (int, error) {
	z, err := zip.OpenReader(path)
	if err != nil {
		return 0, err
	}
	defer z.Close()
	for _, f := range z.File {
		if f.Name != "xl/worksheets/sheet1.xml" {
			continue
		}
		rc, err := f.Open()
		if err != nil {
			return 0, err
		}
		defer rc.Close()
		_, err = io.Copy(io.Discard, rc)
		return 0, err
	}
	return 0, fmt.Errorf("%s has no xl/worksheets/sheet1.xml", path)
}
