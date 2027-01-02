package hypaxel

import (
	"bytes"
	"errors"
	"fmt"
	"io"
	"reflect"
	"strings"
	"testing"
)

const mainNS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"

func sheetWithMerges(t *testing.T, merges, sheetData string) []byte {
	t.Helper()
	return singleSheet(t, `<worksheet xmlns="`+mainNS+`">`+sheetData+`<mergeCells count="9">`+merges+
		`</mergeCells><pageMargins left="0.7" right="0.7" top="0.75" bottom="0.75" header="0.3" footer="0.3"/></worksheet>`, "")
}

func mustMergedRanges(t *testing.T, r *Reader, name string) []MergedRange {
	t.Helper()
	got, err := r.MergedRanges(name)
	noErr(t, err)
	return got
}

func wantRanges(t *testing.T, got []MergedRange, want ...MergedRange) {
	t.Helper()
	if len(got) != len(want) || len(want) > 0 && !reflect.DeepEqual(got, want) {
		t.Errorf("merged ranges:\n got %v\nwant %v", got, want)
	}
}

var (
	// A1:G1, B2:D2, E2:G2
	salesMerges = []MergedRange{{0, 0, 0, 6}, {1, 1, 1, 3}, {1, 4, 1, 6}}
	// A1:A4, D1:F3, B6:C6
	layoutMerges = []MergedRange{{0, 0, 3, 0}, {0, 3, 2, 5}, {5, 1, 5, 2}}
)

func TestReadMergedRangesSavedByExcelAndLibreOffice(t *testing.T) {
	for _, file := range []string{"excel-merges.xlsx", "libreoffice-merges.xlsx"} {
		t.Run(file, func(t *testing.T) {
			r, err := OpenReader("../testdata/reader/" + file)
			noErr(t, err)
			defer r.Close()
			wantRanges(t, mustMergedRanges(t, r, "Sales"), salesMerges...)
			wantRanges(t, mustMergedRanges(t, r, "layout"), layoutMerges...)
			got, err := r.MergedRangesAt(0)
			noErr(t, err)
			wantRanges(t, got, salesMerges...)

			tables := mustTables(t, r, "Sales")
			if len(tables) != 1 || tables[0].FirstRow != 2 || tables[0].FirstColumn != 0 || tables[0].LastRow != 8 || tables[0].LastColumn != 6 {
				t.Errorf("tables: %+v", tables)
			}
			rows, err := r.Rows("Sales")
			noErr(t, err)
			defer rows.Close()
			if row := mustNext(t, rows); row.Index() != 0 {
				t.Errorf("first row index = %d", row.Index())
			}
		})
	}
}

func TestReadMergedTitleSavedByNumbers(t *testing.T) {
	r, err := OpenReader("../testdata/reader/numbers.xlsx")
	noErr(t, err)
	defer r.Close()
	got, err := r.MergedRangesAt(0)
	noErr(t, err)
	wantRanges(t, got, MergedRange{1, 0, 1, 4})
}

func TestMergedRangesRoundTripThroughTheWriter(t *testing.T) {
	source, err := OpenReader("../testdata/reader/excel-merges.xlsx")
	noErr(t, err)
	defer source.Close()
	ranges := mustMergedRanges(t, source, "Layout")
	data := writeBook(t, func(w *Writer) {
		s := mustSheet(t, w, "Copy")
		noErr(t, s.WriteRow("x"))
		for _, m := range ranges {
			noErr(t, s.MergeCells(m.FirstRow, m.FirstColumn, m.LastRow, m.LastColumn))
		}
	})
	copied := openBytes(t, data)
	wantRanges(t, mustMergedRanges(t, copied, "Copy"), ranges...)
	wantRanges(t, mustMergedRanges(t, copied, "Copy"), layoutMerges...)
}

func TestMergedRangesNormaliseReversedAndSkipSingleCellRanges(t *testing.T) {
	data := sheetWithMerges(t, `<mergeCell ref="C5:A1"/><mergeCell ref="B7"/><mergeCell ref="D9:D9"/><mergeCell ref=" $A$10:$B$10 "/><x:mergeCell xmlns:x="urn:x" ref="A3:B2"></x:mergeCell>`, "<sheetData/>")
	got, err := openBytes(t, data).MergedRangesAt(0)
	noErr(t, err)
	wantRanges(t, got, MergedRange{0, 0, 4, 2}, MergedRange{1, 0, 2, 1}, MergedRange{9, 0, 9, 1})
}

func TestMergedRangesAreZeroBasedUpToTheLastCell(t *testing.T) {
	data := sheetWithMerges(t, `<mergeCell ref="XFC1048575:XFD1048576"/><mergeCell ref="A1:B1"/><mergeCell ref="A2:XFD1048574"/>`, "<sheetData/>")
	got, err := openBytes(t, data).MergedRangesAt(0)
	noErr(t, err)
	wantRanges(t, got, MergedRange{0, 0, 0, 1}, MergedRange{1, 0, MaxRows - 3, MaxColumns - 1}, MergedRange{MaxRows - 2, MaxColumns - 2, MaxRows - 1, MaxColumns - 1})
}

func TestMergedRangesRejectUnparseableAndOutOfSheetReferences(t *testing.T) {
	for _, merge := range []string{
		`<mergeCell/>`,
		`<mergeCell ref=""/>`,
		`<mergeCell ref="A1:"/>`,
		`<mergeCell ref="A:B"/>`,
		`<mergeCell ref="A1:B2:C3"/>`,
		`<mergeCell ref="1A:B2"/>`,
		`<mergeCell ref="A0:B2"/>`,
		`<mergeCell ref="A1:XFE2"/>`,
		`<mergeCell ref="A1:B1048577"/>`,
	} {
		_, err := openBytes(t, sheetWithMerges(t, merge, "<sheetData/>")).MergedRangesAt(0)
		wantErr(t, err, ErrMalformed)
		var re *ReadError
		if !errors.As(err, &re) || re.Part != "xl/worksheets/sheet1.xml" || !strings.Contains(err.Error(), "no valid cell range") {
			t.Errorf("%s: %v", merge, err)
		}
	}
}

func TestMergedRangesEnforceWithMaxMergedRanges(t *testing.T) {
	var merges strings.Builder
	for i := 1; i <= 3; i++ {
		fmt.Fprintf(&merges, `<mergeCell ref="A%d:B%d"/>`, i, i)
	}
	merges.WriteString(`<mergeCell ref="C1"/>`)
	data := sheetWithMerges(t, merges.String(), "<sheetData/>")
	got, err := openBytes(t, data, WithMaxMergedRanges(3)).MergedRangesAt(0)
	noErr(t, err)
	if len(got) != 3 {
		t.Errorf("got %v", got)
	}
	_, err = openBytes(t, data, WithMaxMergedRanges(2)).MergedRangesAt(0)
	wantErr(t, err, ErrLimitExceeded)
	contains(t, err.Error(), "WithMaxMergedRanges")
}

func TestRowsIgnoreMalformedMergeCells(t *testing.T) {
	const sheetData = `<sheetData><row r="1"><c r="A1"><v>1</v></c></row><row r="2"><c r="A2"><v>2</v></c></row></sheetData>`
	for _, merges := range []string{`<mergeCell ref="nope"/>`, `<mergeCell ref="A1:B1"/><!x>`} {
		data := sheetWithMerges(t, merges, sheetData)
		wantRows(t, dump(t, data, "S"), dr(0, "1"), dr(1, "2"))
		_, err := openBytes(t, data).MergedRangesAt(0)
		wantErr(t, err, ErrMalformed)
	}
}

func TestMergedRangesOfSheetsWithoutThem(t *testing.T) {
	for _, sheet := range []string{
		`<worksheet xmlns="` + mainNS + `"><sheetData/></worksheet>`,
		`<worksheet xmlns="` + mainNS + `"><sheetData><row r="1"><c r="A1"><v>1</v></c></row></sheetData></worksheet>`,
		`<worksheet xmlns="` + mainNS + `"/>`,
	} {
		wantRanges(t, mustMergedRanges(t, openBytes(t, singleSheet(t, sheet, "")), "s"))
	}
	r := openBytes(t, sheetWithMerges(t, "", "<sheetData/>"))
	got, err := r.MergedRangesAt(0)
	noErr(t, err)
	wantRanges(t, got)
	_, err = r.MergedRanges("Missing")
	wantErr(t, err, ErrSheetNotFound)
	for _, index := range []int{1, -1} {
		_, err = r.MergedRangesAt(index)
		wantErr(t, err, ErrSheetNotFound)
	}
}

func TestMergedRangesReportMissingWorksheetPartAndIgnoreChartSheets(t *testing.T) {
	const workbook = `<workbook xmlns="` + mainNS + `" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Gone" sheetId="1" r:id="rId1"/><sheet name="Chart" sheetId="2" r:id="rId2"/><sheet name="NoRel" sheetId="3"/></sheets></workbook>`
	const rels = `<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chartsheet" Target="chartsheets/sheet1.xml"/></Relationships>`
	r := openBytes(t, pkg(t, "_rels/.rels", rootRels, "xl/workbook.xml", workbook, "xl/_rels/workbook.xml.rels", rels))
	_, err := r.MergedRanges("Gone")
	wantErr(t, err, ErrMalformed)
	got, err := r.MergedRanges("Chart")
	noErr(t, err)
	wantRanges(t, got)
	_, err = r.MergedRanges("NoRel")
	wantErr(t, err, ErrMalformed)
}

func TestMergedRangesSkipLargeCellDataOfAWrittenSheet(t *testing.T) {
	data := writeBook(t, func(w *Writer) {
		s := mustSheet(t, w, "Data")
		noErr(t, s.MergeCells(0, 0, 0, 2))
		for i := range 20_000 {
			noErr(t, s.WriteRow(i, `text </sheetData> & <mergeCell ref="A1:Z9"/>`, float64(i)*0.5))
		}
		noErr(t, s.MergeCells(19_999, 1, 20_000, 2))
	})
	for _, concurrent := range []bool{false, true} {
		got, err := openBytes(t, data, WithConcurrentInflate(concurrent)).MergedRangesAt(0)
		noErr(t, err)
		wantRanges(t, got, MergedRange{0, 0, 0, 2}, MergedRange{19_999, 1, 20_000, 2})
	}
}

func TestMergedRangesReportADamagedZipEntry(t *testing.T) {
	data := sheetWithMerges(t, `<mergeCell ref="A1:B2"/>`, "<sheetData/>")
	// Corrupt the stored CRC-32 of the worksheet in the central directory and the local header.
	name := []byte("xl/worksheets/sheet1.xml")
	damaged := bytes.Clone(data)
	for i := 0; ; {
		j := bytes.Index(damaged[i:], name)
		if j < 0 {
			break
		}
		at := i + j
		switch {
		case at >= 30 && bytes.Equal(damaged[at-30:at-26], []byte("PK\x03\x04")):
			damaged[at-30+14] ^= 0xFF
		case at >= 46 && bytes.Equal(damaged[at-46:at-42], []byte("PK\x01\x02")):
			damaged[at-46+16] ^= 0xFF
		}
		i = at + len(name)
	}
	_, err := openBytes(t, damaged).MergedRangesAt(0)
	wantErr(t, err, ErrMalformed)
}

// chunkReader returns at most n bytes per Read, so that tokens straddle buffer refills.
type chunkReader struct {
	data []byte
	n    int
}

func (c *chunkReader) Read(p []byte) (int, error) {
	if len(c.data) == 0 {
		return 0, io.EOF
	}
	n := copy(p[:min(len(p), c.n)], c.data)
	c.data = c.data[n:]
	return n, nil
}

func readMergedPart(xml string, chunk int) ([]MergedRange, error) {
	x := newXMLReader(&chunkReader{[]byte(xml), chunk}, "test.xml")
	x.buf = make([]byte, max(chunk, 16))
	return readMergedRanges(x, 1<<30)
}

func TestSkipToEndTagFindsTheEndOfSheetDataAcrossBufferBoundaries(t *testing.T) {
	tricky := `<row r="1"><c r="A1" t="inlineStr"><is><t>sheetData &lt;/sheetData&gt;</t></is></c></row>` +
		`<!-- </sheetData> --><row><c><v><![CDATA[</sheetData><mergeCell ref="Z1:Z2"/>]]></v></c></row>` +
		`<?pi </x:sheetData>?><sheetDataX/><row/></sheetDataX><x:sheetDatum/>`
	xml := `<?xml version="1.0"?><x:worksheet xmlns:x="` + mainNS + `"><x:dimension ref="A1"/><x:sheetData>` + tricky + tricky +
		`</x:sheetData ><x:mergeCells><x:mergeCell ref="B2:C3"/></x:mergeCells><x:extLst><x:ext/></x:extLst></x:worksheet>`
	for chunk := 1; chunk <= 96; chunk++ {
		got, err := readMergedPart(xml, chunk)
		if err != nil {
			t.Fatalf("chunk %d: %v", chunk, err)
		}
		wantRanges(t, got, MergedRange{1, 1, 2, 2})
	}
	plain := strings.ReplaceAll(strings.ReplaceAll(xml, "x:", ""), "xmlns:x", "xmlns")
	got, err := readMergedPart(plain, 16)
	noErr(t, err)
	wantRanges(t, got, MergedRange{1, 1, 2, 2})
}

func TestSkipToEndTagStaysLinearOnCraftedInput(t *testing.T) {
	for _, c := range []struct{ name, text, markup string }{
		{"text", strings.Repeat("a", 300_000), ""},
		{"rare bytes", strings.Repeat("D!?", 100_000), ""},
		{"end tags without '>'", strings.Repeat("</sheetData", 30_000), ""},
		{"prefixes", "</x:" + strings.Repeat("sheetData:", 30_000), ""},
		{"end tags with space", strings.Repeat("</sheetData ", 30_000), ""},
		{"processing instructions", "", strings.Repeat("<?a?>", 400_000)},
		{"comments", "", strings.Repeat("<!---->", 300_000)},
		{"CDATA", "", strings.Repeat("<![CDATA[]]>", 200_000)},
		{"mixed", "", strings.Repeat("<?a?>D<!---->sheetData<![CDATA[]]>!?", 50_000)},
	} {
		xml := `<worksheet><sheetData><row><c t="inlineStr"><is><t>` + c.text + `</t></is></c></row>` + c.markup +
			`</sheetData><mergeCells><mergeCell ref="A1:B1"/></mergeCells></worksheet>`
		x := newXMLReader(strings.NewReader(xml), "test.xml")
		got, err := readMergedRanges(x, 1<<30)
		noErr(t, err)
		wantRanges(t, got, MergedRange{0, 0, 0, 1})
		// Each of the three searches looks at every byte about once.
		if x.skipScanned > 4*len(xml) {
			t.Errorf("%s: the skip looked at %d bytes of %d", c.name, x.skipScanned, len(xml))
		}
	}
}

func TestSkipToEndTagRejectsBrokenSheetData(t *testing.T) {
	for _, c := range []struct{ body, message string }{
		{"<sheetData><row>", "end of XML"},
		{"<sheetData><!-- open", "end of XML"},
		{"<sheetData></sheetData", "end of XML"},
		{"<sheetData><!DOCTYPE x></sheetData>", "document type"},
		{"<sheetData><!ELEMENT x></sheetData>", "markup declaration"},
		{"<sheetData></sheetData></worksheet></worksheet>", "unbalanced"},
	} {
		_, err := readMergedPart("<worksheet>"+c.body, 64)
		wantErr(t, err, ErrMalformed)
		contains(t, err.Error(), c.message)
	}
}

func FuzzMergedRanges(f *testing.F) {
	f.Add(`<worksheet><sheetData><row><c><v>1</v></c></row><!-- </sheetData> --></sheetData><mergeCells><mergeCell ref="B2:A1"/></mergeCells></worksheet>`, uint8(3))
	f.Add(`<x:worksheet xmlns:x="a"><x:sheetData><?p </x:sheetData>?><![CDATA[</sheetData>]]></x:sheetData ><x:mergeCells><x:mergeCell ref="C3"/></x:mergeCells></x:worksheet>`, uint8(0))
	f.Fuzz(func(t *testing.T, xml string, chunk uint8) {
		got, err := readMergedPart(xml, 1+int(chunk))
		want, wantErr := readMergedPart(xml, len(xml)+1)
		if (err == nil) != (wantErr == nil) || err == nil && !reflect.DeepEqual(got, want) {
			t.Fatalf("chunk %d: got %v, %v; whole: %v, %v", 1+int(chunk), got, err, want, wantErr)
		}
	})
}
