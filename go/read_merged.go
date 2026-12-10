package hypaxel

import (
	"cmp"
	"fmt"
	"slices"
	"strings"
)

// MergedRange is a range of merged cells. Its fields are the arguments that
// [Sheet.MergeCells] takes.
type MergedRange struct {
	// FirstRow, FirstColumn, LastRow and LastColumn are 1-based and inclusive.
	FirstRow, FirstColumn, LastRow, LastColumn int
}

// MergedRanges returns the merged ranges of the sheet with this name, matched exactly and then
// ignoring case. See [Reader.MergedRangesAt].
func (r *Reader) MergedRanges(name string) ([]MergedRange, error) {
	index, err := r.sheetIndex(name)
	if err != nil {
		return nil, err
	}
	return r.MergedRangesAt(index)
}

// MergedRangesAt returns the merged ranges of the sheet at a 0-based position in
// [Reader.Sheets].
//
// The file stores merged ranges after the rows, so each call decompresses the worksheet part
// once more and skips the cell data without parsing it; reading rows does not look at them.
// Ranges are returned from top to bottom, then left to right, whatever order the file lists
// them in. A reversed range such as C5:A1 is returned as A1:C5, and a range of a single cell is
// left out, since it merges nothing. A reference that cannot be parsed or lies outside the
// sheet fails with [ErrMalformed] in a [*ReadError] naming the part. [WithMaxMergedRanges]
// bounds the number of ranges. A chart sheet has no merged ranges.
func (r *Reader) MergedRangesAt(index int) ([]MergedRange, error) {
	if index < 0 || index >= len(r.sheets) {
		return nil, fmt.Errorf("%w: no sheet at index %d", ErrSheetNotFound, index)
	}
	info := r.sheets[index]
	if info.Kind == SheetKindChartsheet {
		return nil, nil
	}
	if info.part == "" {
		return nil, partError("xl/workbook.xml", ErrMalformed, "sheet %q has no relationship to a worksheet part", info.Name)
	}
	if r.find(info.part) == nil {
		return nil, partError(info.part, ErrMalformed, "the worksheet part of sheet %q is missing", info.Name)
	}
	x, rc, err := r.open(info.part)
	if err != nil {
		return nil, err
	}
	rc = r.overlap(x, rc)
	defer rc.Close()
	return readMergedRanges(x, r.cfg.maxMergedRanges)
}

func readMergedRanges(x *xmlReader, limit int) ([]MergedRange, error) {
	var ranges []MergedRange
	inMergeCells := false
	for {
		ev, err := x.next()
		if err != nil {
			return nil, err
		}
		if ev == xmlEOF {
			break
		}
		if ev == xmlEnd {
			if inMergeCells && x.depth == 1 {
				if err := x.drain(); err != nil {
					return nil, err
				}
				break
			}
			continue
		}
		if ev != xmlStart && ev != xmlEmpty {
			continue
		}
		level := x.depth
		if ev == xmlStart {
			level--
		}
		if level == 0 {
			continue
		}
		if level == 1 && ev == xmlStart {
			switch string(x.name) {
			case "sheetData":
				err = x.skipToEndTag("sheetData")
			case "mergeCells":
				inMergeCells = true
			default:
				err = x.skipElement()
			}
			if err != nil {
				return nil, err
			}
			continue
		}
		if level == 2 && inMergeCells && string(x.name) == "mergeCell" {
			ref, _ := attr(x.attrs, "ref")
			rng, ok := parseMergedRange(ref)
			if !ok {
				return nil, x.malformed("a merged range has no valid cell range")
			}
			if rng.FirstRow != rng.LastRow || rng.FirstColumn != rng.LastColumn {
				if len(ranges) >= limit {
					return nil, partError(x.part, ErrLimitExceeded, "the sheet has more than %d merged ranges (see WithMaxMergedRanges)", limit)
				}
				ranges = append(ranges, rng)
			}
		}
		if ev == xmlStart {
			if err := x.skipElement(); err != nil {
				return nil, err
			}
		}
	}
	slices.SortStableFunc(ranges, func(a, b MergedRange) int {
		return cmp.Or(cmp.Compare(a.FirstRow, b.FirstRow), cmp.Compare(a.FirstColumn, b.FirstColumn))
	})
	return ranges, nil
}

// parseMergedRange parses A1:C3 or a single cell; a reversed range such as C3:A1 is normalised.
func parseMergedRange(raw []byte) (MergedRange, bool) {
	first, last, found := strings.Cut(string(trimSpace(raw)), ":")
	if !found {
		last = first
	}
	r1, c1, ok1 := parseCellRef(first)
	r2, c2, ok2 := parseCellRef(last)
	if !ok1 || !ok2 {
		return MergedRange{}, false
	}
	return MergedRange{min(r1, r2), min(c1, c2), max(r1, r2), max(c1, c2)}, true
}
