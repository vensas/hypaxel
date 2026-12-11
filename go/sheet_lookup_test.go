package hypaxel

import (
	"errors"
	"fmt"
	"testing"
)

func sheetLookupReader(t *testing.T) *Reader {
	t.Helper()
	const workbook = `<workbook xmlns="` + mainNS + `" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Gone" sheetId="1" r:id="rId1"/><sheet name="NoRel" sheetId="2"/></sheets></workbook>`
	const rels = `<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>`
	return openBytes(t, pkg(t, "_rels/.rels", rootRels, "xl/workbook.xml", workbook, "xl/_rels/workbook.xml.rels", rels))
}

var sheetLookups = map[string]func(r *Reader, index int) error{
	"rows": func(r *Reader, index int) error {
		rows, err := r.RowsAt(index)
		if err == nil {
			rows.Close()
		}
		return err
	},
	"tables": func(r *Reader, index int) error {
		_, err := r.TablesAt(index)
		return err
	},
	"merged ranges": func(r *Reader, index int) error {
		_, err := r.MergedRangesAt(index)
		return err
	},
}

func TestSheetLookupRejectsAnIndexOutOfRange(t *testing.T) {
	r := sheetLookupReader(t)
	for name, lookup := range sheetLookups {
		for _, index := range []int{2, -1} {
			t.Run(fmt.Sprintf("%s/%d", name, index), func(t *testing.T) {
				err := lookup(r, index)
				wantErr(t, err, ErrSheetNotFound)
				if want := fmt.Sprintf("hypaxel: sheet not found: no sheet at index %d", index); err.Error() != want {
					t.Errorf("got %q, want %q", err.Error(), want)
				}
			})
		}
	}
}

func TestSheetLookupReportsMissingWorksheetParts(t *testing.T) {
	r := sheetLookupReader(t)
	cases := []struct {
		index   int
		part    string
		message string
	}{
		{1, "xl/workbook.xml", `sheet "NoRel" has no relationship to a worksheet part`},
		{0, "xl/worksheets/sheet1.xml", `the worksheet part of sheet "Gone" is missing`},
	}
	for _, name := range []string{"rows", "merged ranges"} {
		for _, c := range cases {
			t.Run(fmt.Sprintf("%s/%d", name, c.index), func(t *testing.T) {
				err := sheetLookups[name](r, c.index)
				wantErr(t, err, ErrMalformed)
				var re *ReadError
				if !errors.As(err, &re) {
					t.Fatalf("got %T, want *ReadError", err)
				}
				if re.Part != c.part || re.Message != c.message {
					t.Errorf("got part %q message %q, want %q %q", re.Part, re.Message, c.part, c.message)
				}
			})
		}
	}
}

func TestSheetLookupFindsNoTablesWithoutAWorksheetPart(t *testing.T) {
	r := sheetLookupReader(t)
	for _, index := range []int{0, 1} {
		got, err := r.TablesAt(index)
		noErr(t, err)
		if len(got) != 0 {
			t.Errorf("tables at %d: got %v, want none", index, got)
		}
	}
}
