package hypaxel

import (
	"bytes"
	"errors"
	"math"
	"reflect"
	"slices"
	"strings"
	"testing"
	"time"
)

func writeWithProperties(t *testing.T, p *DocumentProperties) []byte {
	t.Helper()
	return writeBook(t, func(w *Writer) {
		if p != nil {
			noErr(t, w.SetProperties(*p))
		}
		s := mustSheet(t, w, "Data")
		noErr(t, s.WriteRow("a", 1))
	})
}

func readProperties(t *testing.T, data []byte) DocumentProperties {
	t.Helper()
	p, err := openBytes(t, data).Properties()
	noErr(t, err)
	return p
}

func utc(y int, m time.Month, d, h, mi, s int) time.Time {
	return time.Date(y, m, d, h, mi, s, 0, time.UTC)
}

func fullProperties() DocumentProperties {
	p := DocumentProperties{
		Title:          `Quarterly <orders> & "more"`,
		Subject:        "Subject",
		Author:         "Author",
		Keywords:       "a; b",
		Description:    "  line one\nline two\r\n",
		Category:       "Category",
		Status:         "Final",
		LastModifiedBy: "Editor",
		Company:        "Company",
		Manager:        "Manager",
		Application:    "Report service",
		Created:        utc(2024, 5, 1, 12, 0, 0),
		Modified:       utc(2024, 5, 2, 8, 30, 15),
	}
	p.SetCustom("Text", "value _x0041_ \U0001F600")
	p.SetCustom("Number", -1.5e-7)
	p.SetCustom("Integer", 42)
	p.SetCustom("Yes", true)
	p.SetCustom("No", false)
	p.SetCustom("When", utc(1900, 1, 1, 0, 0, 0))
	p.SetCustom("Name with \"quotes\" & <brackets>\tand tab", "x")
	return p
}

func partNames(t *testing.T, data []byte) []string {
	t.Helper()
	var names []string
	for name := range unzip(t, data) {
		names = append(names, name)
	}
	return names
}

func hasDocProps(names []string) bool {
	for _, name := range names {
		if strings.HasPrefix(name, "docProps/") {
			return true
		}
	}
	return false
}

func TestOutputWithoutPropertiesIsUnchanged(t *testing.T) {
	plain := writeWithProperties(t, nil)
	if empty := writeWithProperties(t, &DocumentProperties{}); !bytes.Equal(empty, plain) {
		t.Error("empty properties changed the output")
	}
	if names := partNames(t, plain); hasDocProps(names) {
		t.Errorf("parts %v", names)
	}
	if p := readProperties(t, plain); !reflect.DeepEqual(p, DocumentProperties{}) {
		t.Errorf("properties of a plain workbook: %+v", p)
	}
	// Properties set and then cleared leave no trace either.
	cleared := writeBook(t, func(w *Writer) {
		noErr(t, w.SetProperties(DocumentProperties{Title: "t"}))
		noErr(t, w.SetProperties(DocumentProperties{}))
		s := mustSheet(t, w, "Data")
		noErr(t, s.WriteRow("a", 1))
	})
	if !bytes.Equal(cleared, plain) {
		t.Error("cleared properties changed the output")
	}
}

func TestPropertiesRoundTrip(t *testing.T) {
	full := fullProperties()
	data := writeWithProperties(t, &full)
	parts := unzip(t, data)
	for _, part := range []string{"docProps/core.xml", "docProps/app.xml", "docProps/custom.xml"} {
		if _, ok := parts[part]; !ok {
			t.Errorf("%s missing", part)
		}
	}
	got := readProperties(t, data)
	want := fullProperties()
	// Integers are written and read as numbers.
	want.Custom[2].Value = 42.0
	if !reflect.DeepEqual(got, want) {
		t.Errorf("round trip:\n got %+v\nwant %+v", got, want)
	}
	if v, ok := got.CustomValue("yes"); !ok || v != true {
		t.Errorf("CustomValue(yes) = %v, %v", v, ok)
	}
	if _, ok := got.CustomValue("missing"); ok {
		t.Error("CustomValue of a missing name")
	}
}

func TestPropertiesXMLMatchesTheRustCore(t *testing.T) {
	full := fullProperties()
	parts := unzip(t, writeWithProperties(t, &full))
	const decl = xmlDeclaration
	want := map[string]string{
		"docProps/core.xml": decl + `<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">` +
			`<dc:title>Quarterly &lt;orders&gt; &amp; &quot;more&quot;</dc:title><dc:subject>Subject</dc:subject><dc:creator>Author</dc:creator><cp:keywords>a; b</cp:keywords>` +
			`<dc:description>  line one&#10;line two&#13;&#10;</dc:description><cp:lastModifiedBy>Editor</cp:lastModifiedBy><cp:category>Category</cp:category><cp:contentStatus>Final</cp:contentStatus>` +
			`<dcterms:created xsi:type="dcterms:W3CDTF">2024-05-01T12:00:00Z</dcterms:created><dcterms:modified xsi:type="dcterms:W3CDTF">2024-05-02T08:30:15Z</dcterms:modified></cp:coreProperties>`,
		"docProps/app.xml": decl + `<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">` +
			`<Application>Report service</Application><Manager>Manager</Manager><Company>Company</Company></Properties>`,
		"docProps/custom.xml": decl + `<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">` +
			`<property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="2" name="Text"><vt:lpwstr>value _x0041_ ` + "\U0001F600" + `</vt:lpwstr></property>` +
			`<property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="3" name="Number"><vt:r8>-1.5e-07</vt:r8></property>` +
			`<property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="4" name="Integer"><vt:r8>42</vt:r8></property>` +
			`<property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="5" name="Yes"><vt:bool>true</vt:bool></property>` +
			`<property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="6" name="No"><vt:bool>false</vt:bool></property>` +
			`<property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="7" name="When"><vt:filetime>1900-01-01T00:00:00Z</vt:filetime></property>` +
			`<property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="8" name="Name with &quot;quotes&quot; &amp; &lt;brackets&gt;&#9;and tab"><vt:lpwstr>x</vt:lpwstr></property></Properties>`,
	}
	for part, xml := range want {
		if parts[part] != xml {
			t.Errorf("%s:\n got %s\nwant %s", part, parts[part], xml)
		}
	}
	contains(t, parts["[Content_Types].xml"],
		`<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>`+
			`<Override PartName="/docProps/core.xml" ContentType="application/vnd.openxmlformats-package.core-properties+xml"/>`+
			`<Override PartName="/docProps/app.xml" ContentType="application/vnd.openxmlformats-officedocument.extended-properties+xml"/>`+
			`<Override PartName="/docProps/custom.xml" ContentType="application/vnd.openxmlformats-officedocument.custom-properties+xml"/></Types>`)
	contains(t, parts["_rels/.rels"],
		`Target="xl/workbook.xml"/>`+
			`<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>`+
			`<Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>`+
			`<Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/custom-properties" Target="docProps/custom.xml"/></Relationships>`)
}

func TestPropertyPartsPrecedeTheContentTypes(t *testing.T) {
	p := DocumentProperties{Title: "t"}
	data := writeWithProperties(t, &p)
	var names []string
	for name := range bytes.SplitSeq(data, []byte("PK\x03\x04")) {
		if len(name) >= 26 {
			n := int(name[22]) | int(name[23])<<8
			names = append(names, string(name[26:26+n]))
		}
	}
	want := []string{"xl/worksheets/sheet1.xml", "xl/styles.xml", "xl/workbook.xml", "xl/_rels/workbook.xml.rels", "docProps/core.xml", "[Content_Types].xml", "_rels/.rels"}
	if !reflect.DeepEqual(names, want) {
		t.Errorf("part order %v", names)
	}
}

func TestOnlyThePropertyPartsInUseAreWritten(t *testing.T) {
	core := partNames(t, writeWithProperties(t, &DocumentProperties{Title: "t"}))
	if !slices.Contains(core, "docProps/core.xml") || slices.Contains(core, "docProps/app.xml") || slices.Contains(core, "docProps/custom.xml") {
		t.Errorf("title only: %v", core)
	}
	created := unzip(t, writeWithProperties(t, &DocumentProperties{Created: utc(2024, 1, 2, 3, 4, 5)}))
	if _, ok := created["docProps/core.xml"]; !ok {
		t.Error("a date alone gives no core part")
	}
	app := unzip(t, writeWithProperties(t, &DocumentProperties{Company: "c"}))
	if _, ok := app["docProps/app.xml"]; !ok || len(app) != 7 {
		t.Errorf("company only: %d parts", len(app))
	}
	contains(t, app["_rels/.rels"], `<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties" Target="docProps/app.xml"/>`)

	var p DocumentProperties
	p.SetCustom("k", "v")
	data := writeWithProperties(t, &p)
	custom := partNames(t, data)
	if !slices.Contains(custom, "docProps/custom.xml") || slices.Contains(custom, "docProps/core.xml") || slices.Contains(custom, "docProps/app.xml") {
		t.Errorf("custom only: %v", custom)
	}
	if v, ok := readProperties(t, data).CustomValue("K"); !ok || v != "v" {
		t.Errorf("CustomValue(K) = %v, %v", v, ok)
	}
}

func TestTheSamePropertiesGiveTheSameBytes(t *testing.T) {
	p := fullProperties()
	first, second := writeWithProperties(t, &p), writeWithProperties(t, &p)
	if !bytes.Equal(first, second) {
		t.Error("the same properties gave different bytes")
	}
	later := fullProperties()
	later.Created = later.Created.Add(time.Second)
	if bytes.Equal(first, writeWithProperties(t, &later)) {
		t.Error("a different date gave the same bytes")
	}
}

func TestPropertyDatesAreWrittenInUTCToTheSecond(t *testing.T) {
	berlin := time.FixedZone("CEST", 2*60*60)
	p := DocumentProperties{Created: time.Date(2024, 5, 1, 14, 0, 0, 750_000_000, berlin), Modified: utc(1, 1, 1, 0, 0, 1)}
	p.SetCustom("Due", time.Date(9999, 12, 31, 23, 59, 59, 999_999_999, time.UTC))
	parts := unzip(t, writeWithProperties(t, &p))
	contains(t, parts["docProps/core.xml"], ">2024-05-01T12:00:00Z<", ">0001-01-01T00:00:01Z<")
	contains(t, parts["docProps/custom.xml"], "<vt:filetime>9999-12-31T23:59:59Z</vt:filetime>")
	// SetProperties works on a copy: changing the caller's slice later has no effect.
	var q DocumentProperties
	q.SetCustom("A", "before")
	data := writeBook(t, func(w *Writer) {
		noErr(t, w.SetProperties(q))
		q.Custom[0].Value = "after"
	})
	if v, _ := readProperties(t, data).CustomValue("a"); v != "before" {
		t.Errorf("custom value %v", v)
	}
}

func TestALaterSetPropertiesCallReplacesTheProperties(t *testing.T) {
	data := writeBook(t, func(w *Writer) {
		noErr(t, w.SetProperties(DocumentProperties{Title: "first"}))
		mustSheet(t, w, "Data")
		noErr(t, w.SetProperties(DocumentProperties{Author: "second"}))
	})
	p := readProperties(t, data)
	if p.Title != "" || p.Author != "second" {
		t.Errorf("title %q, author %q", p.Title, p.Author)
	}
}

func TestSetCustomReplacesANameIgnoringCase(t *testing.T) {
	var p DocumentProperties
	p.SetCustom("Rev", 1)
	p.SetCustom("REV", 2)
	if len(p.Custom) != 1 || p.Custom[0].Name != "Rev" || p.Custom[0].Value != 2 {
		t.Errorf("custom %+v", p.Custom)
	}
	if p.IsZero() || !(&DocumentProperties{}).IsZero() {
		t.Error("IsZero")
	}
}

func TestInvalidPropertiesAreRejectedWhenSet(t *testing.T) {
	var buf bytes.Buffer
	w := NewWriter(&buf)
	custom := func(name string, value any) DocumentProperties {
		return DocumentProperties{Custom: []CustomProperty{{name, value}}}
	}
	for _, bad := range []DocumentProperties{
		{Title: "bell\a"},
		{Company: "\uFFFE"},
		{Manager: "\uFFFF"},
		{Author: "bad \xff utf-8"},
		{Created: time.Date(10000, 1, 1, 0, 0, 0, 0, time.UTC)},
		{Modified: time.Date(0, 12, 31, 23, 59, 59, 0, time.UTC)},
		custom("", 1),
		custom(strings.Repeat("x", 256), 1),
		custom("n\x00", 1),
		custom("n", math.Inf(1)),
		custom("n", math.NaN()),
		custom("n", "text\x1f"),
		custom("n", []string{"vector"}),
		custom("n", nil),
		custom("n", time.Date(-1, 1, 1, 0, 0, 0, 0, time.UTC)),
		{Custom: []CustomProperty{{"A", true}, {"a", false}}},
	} {
		if err := w.SetProperties(bad); !errors.Is(err, ErrInvalidArgument) {
			t.Errorf("%+v: got %v", bad, err)
		}
	}
	ok := DocumentProperties{Title: "tab\tand\nnew line \uFFFD"}
	ok.SetCustom(strings.Repeat("ü", 255), 1.5)
	ok.SetCustom("f32", float32(0.5))
	ok.SetCustom("u8", uint8(7))
	ok.SetCustom("i64", int64(-3))
	noErr(t, w.SetProperties(ok))
	noErr(t, w.Close())
	if err := w.SetProperties(ok); !errors.Is(err, ErrClosed) {
		t.Errorf("after Close: %v", err)
	}
	got := readProperties(t, buf.Bytes())
	for name, want := range map[string]any{"f32": 0.5, "u8": 7.0, "i64": -3.0} {
		if v, _ := got.CustomValue(name); v != want {
			t.Errorf("%s: %v (%T)", name, v, v)
		}
	}
	if got.Title != ok.Title {
		t.Errorf("title %q", got.Title)
	}
}

func TestSetPropertiesReturnsTheStickyError(t *testing.T) {
	w := NewWriter(&failingWriter{})
	s := mustSheet(t, w, "S")
	noErr(t, s.WriteRow("x"))
	if w.Flush() == nil {
		t.Fatal("Flush to a failing destination succeeded")
	}
	if err := w.SetProperties(DocumentProperties{Title: "t"}); err != w.Err() {
		t.Errorf("got %v, want %v", err, w.Err())
	}
}

func TestReadPropertiesSavedByLibreOffice(t *testing.T) {
	// Written by Hypaxel, then converted by LibreOffice, which reorders the custom properties by
	// name, writes booleans as 1 and splits keywords at semicolons.
	r, err := OpenReader("../testdata/reader/libreoffice-properties.xlsx")
	noErr(t, err)
	defer r.Close()
	p, err := r.Properties()
	noErr(t, err)
	want := DocumentProperties{
		Title:       "Quarterly orders",
		Subject:     "Order export",
		Author:      "Reporting service",
		Keywords:    "orders export",
		Description: "Generated test workbook",
		Category:    "Reports",
		Status:      "Draft",
		Company:     "Example Corp",
		Manager:     "Operations",
		Application: p.Application,
		Created:     utc(2026, 3, 14, 9, 26, 53),
		Modified:    utc(2026, 3, 15, 17, 0, 0),
		Custom: []CustomProperty{
			{"Approved", true},
			{"Department", "Sales"},
			{"Due", utc(2026, 4, 1, 0, 0, 0)},
			{"Ratio", 0.25},
			{"Revision", 7.0},
		},
	}
	if !reflect.DeepEqual(p, want) {
		t.Errorf("properties:\n got %+v\nwant %+v", p, want)
	}
	if !strings.HasPrefix(p.Application, "LibreOffice/") {
		t.Errorf("application %q", p.Application)
	}
	// Rows are still read after the properties.
	rows, err := r.RowsAt(0)
	noErr(t, err)
	defer rows.Close()
	mustNext(t, rows)
}

func TestReadPropertiesSavedByExcelAndOthers(t *testing.T) {
	open := func(name string) DocumentProperties {
		t.Helper()
		r, err := OpenReader("../testdata/reader/" + name)
		noErr(t, err)
		defer r.Close()
		p, err := r.Properties()
		noErr(t, err)
		return p
	}
	p := open("excel.xlsx")
	if p.Application != "Microsoft Macintosh Excel" || !p.Created.Equal(utc(2026, 11, 21, 19, 7, 28)) ||
		!p.Modified.Equal(utc(2026, 11, 21, 19, 7, 28)) || p.Author != "" || len(p.Custom) != 0 {
		t.Errorf("excel.xlsx: %+v", p)
	}
	if p.Created.Location() != time.UTC {
		t.Errorf("created in %v", p.Created.Location())
	}

	// LibreOffice writes empty elements for fields that are not set.
	p = open("libreoffice.xlsx")
	if p.Title != "" || p.Author != "" || p.LastModifiedBy != "" {
		t.Errorf("libreoffice.xlsx: %+v", p)
	}

	// Google Sheets writes no property parts at all.
	if p := open("google-sheets.xlsx"); !reflect.DeepEqual(p, DocumentProperties{}) {
		t.Errorf("google-sheets.xlsx: %+v", p)
	}
	for _, name := range []string{"numbers.xlsx", "excel-merges.xlsx", "libreoffice-merges.xlsx", "excel-totals.xlsx"} {
		open(name)
	}
}

func TestRowsStillReadAfterProperties(t *testing.T) {
	full := fullProperties()
	r := openBytes(t, writeWithProperties(t, &full))
	_, err := r.Properties()
	noErr(t, err)
	rows, err := r.RowsAt(0)
	noErr(t, err)
	defer rows.Close()
	if row := mustNext(t, rows); row.Get(1).Text() != "a" {
		t.Errorf("first cell %v", row.Get(1))
	}
}

const (
	customRels = `<Relationship Id="rId9" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/custom-properties" Target="meta/c.xml"/>`
	customOpen = `<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">`
)

func withRootRels(t *testing.T, rels string, parts ...string) []byte {
	t.Helper()
	root := strings.Replace(rootRels, "</Relationships>", rels+"</Relationships>", 1)
	workbook := `<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheets/></workbook>`
	return pkg(t, append([]string{"_rels/.rels", root, "xl/workbook.xml", workbook}, parts...)...)
}

func TestReadPropertiesFollowsRelationships(t *testing.T) {
	// Strict Open XML names the types differently; the targets need not be the usual names.
	rels := `<Relationship Id="rId2" Type="http://purl.oclc.org/ooxml/officeDocument/relationships/metadata/core-properties" Target="/meta/core.xml"/>` +
		`<Relationship Id="rId3" Type="http://purl.oclc.org/ooxml/officeDocument/relationships/extendedProperties" Target="meta/app.xml"/>` +
		`<Relationship Id="rId4" Type="http://purl.oclc.org/ooxml/officeDocument/relationships/customProperties" Target="meta/custom.xml"/>`
	data := withRootRels(t, rels,
		"meta/core.xml", `<?xml version="1.0"?><coreProperties xmlns="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title> Strict &amp; moved </dc:title><dc:creator/><created>2024-05-01T14:00:00.123+02:00</created><modified>not a date</modified></coreProperties>`,
		"meta/app.xml", `<Properties><HeadingPairs><vt:vector><Company>nested</Company></vt:vector></HeadingPairs><Company><![CDATA[A & B]]></Company><Manager>  </Manager><Pages>3</Pages></Properties>`,
		"meta/custom.xml", customOpen+
			`<property name="i4"><vt:i4> 12 </vt:i4></property>`+
			`<property name="ui8"><vt:ui8>18446744073709551615</vt:ui8></property>`+
			`<property name="decimal"><vt:decimal>1.25</vt:decimal></property>`+
			`<property name="bad number"><vt:r8>1,5</vt:r8></property>`+
			`<property name="hex"><vt:r8>0x10</vt:r8></property>`+
			`<property name="huge"><vt:r8>1e999</vt:r8></property>`+
			`<property name="b0"><vt:bool>0</vt:bool></property>`+
			`<property name="bad bool"><vt:bool>yes</vt:bool></property>`+
			`<property name="str"><vt:lpstr>a&#9;b</vt:lpstr></property>`+
			`<property name="empty"><vt:lpwstr/></property>`+
			`<property name="bstr"><vt:bstr>c</vt:bstr></property>`+
			`<property name="day"><vt:date>2024-05-01</vt:date></property>`+
			`<property name="not a date"><vt:filetime>soon</vt:filetime></property>`+
			`<property name="vector"><vt:vector size="1" baseType="lpwstr"><vt:lpwstr>x</vt:lpwstr></vt:vector></property>`+
			`<property name="blob"><vt:blob>AAAA</vt:blob></property>`+
			`<property><vt:lpwstr>no name</vt:lpwstr></property>`+
			`<property name="I4"><vt:i4>13</vt:i4></property>`+
			`<property name="first wins"><vt:i4>1</vt:i4><vt:i4>2</vt:i4></property>`+
			`<property name="self-closed"/>`+
			`<other><property name="nested"><vt:i4>1</vt:i4></property></other>`+
			`</Properties>`,
		// Not referenced: the relationship wins over the usual name.
		"docProps/custom.xml", customOpen+`<property name="unused"><vt:i4>1</vt:i4></property></Properties>`,
	)
	p, err := openBytes(t, data).Properties()
	noErr(t, err)
	want := DocumentProperties{
		Title:   " Strict & moved ",
		Created: utc(2024, 5, 1, 12, 0, 0),
		Company: "A & B",
		Custom: []CustomProperty{
			{"i4", 13.0},
			{"ui8", 18446744073709551615.0},
			{"decimal", 1.25},
			{"b0", false},
			{"str", "a\tb"},
			{"empty", ""},
			{"bstr", "c"},
			{"day", utc(2024, 5, 1, 0, 0, 0)},
			{"not a date", "soon"},
			{"first wins", 1.0},
		},
	}
	if !reflect.DeepEqual(p, want) {
		t.Errorf("properties:\n got %+v\nwant %+v", p, want)
	}
}

func TestReadPropertiesFallsBackToTheUsualNames(t *testing.T) {
	data := withRootRels(t, "",
		"docProps/core.xml", `<cp:coreProperties xmlns:cp="c" xmlns:dc="d"><dc:title>fallback</dc:title></cp:coreProperties>`,
		"docProps/app.xml", `<Properties><Application>app</Application></Properties>`,
	)
	p, err := openBytes(t, data).Properties()
	noErr(t, err)
	if p.Title != "fallback" || p.Application != "app" || p.Custom != nil {
		t.Errorf("%+v", p)
	}
	// A relationship to a missing part gives empty fields.
	data = withRootRels(t, customRels, "docProps/custom.xml", customOpen+`<property name="unused"><vt:i4>1</vt:i4></property></Properties>`)
	p, err = openBytes(t, data).Properties()
	noErr(t, err)
	if len(p.Custom) != 0 {
		t.Errorf("%+v", p)
	}
}

func TestReadPropertiesRejectsDamagedParts(t *testing.T) {
	for name, tc := range map[string]struct {
		part, xml string
		kind      error
	}{
		"unclosed":      {"docProps/core.xml", `<cp:coreProperties><dc:title>x</dc:title>`, ErrMalformed},
		"doctype":       {"docProps/app.xml", `<!DOCTYPE x [<!ENTITY a "b">]><Properties><Company>&a;</Company></Properties>`, ErrMalformed},
		"entity":        {"docProps/core.xml", `<cp:coreProperties><dc:title>&unknown;</dc:title></cp:coreProperties>`, ErrMalformed},
		"property":      {"docProps/custom.xml", customOpen + `<property name="x"><vt:i4>1</vt:i4>`, ErrMalformed},
		"property name": {"docProps/custom.xml", customOpen + `<property name="&bad;"><vt:i4>1</vt:i4></property></Properties>`, ErrMalformed},
		"text budget":   {"docProps/core.xml", `<cp:coreProperties><dc:title>` + strings.Repeat("x", maxPropertyBytes/2) + `</dc:title><dc:subject>` + strings.Repeat("y", maxPropertyBytes/2+1) + `</dc:subject></cp:coreProperties>`, ErrLimitExceeded},
	} {
		t.Run(name, func(t *testing.T) {
			_, err := openBytes(t, withRootRels(t, "", tc.part, tc.xml)).Properties()
			var readErr *ReadError
			if !errors.Is(err, tc.kind) || !errors.As(err, &readErr) || readErr.Part != tc.part {
				t.Errorf("got %v", err)
			}
		})
	}
}

func TestReadPropertiesLimitsCustomProperties(t *testing.T) {
	var b strings.Builder
	b.WriteString(customOpen)
	for i := range maxCustomProperties + 1 {
		b.WriteString(`<property name="p`)
		b.Write(appendUint(nil, uint64(i)))
		b.WriteString(`"><vt:bool>1</vt:bool></property>`)
	}
	b.WriteString("</Properties>")
	_, err := openBytes(t, withRootRels(t, "", "docProps/custom.xml", b.String())).Properties()
	if !errors.Is(err, ErrLimitExceeded) {
		t.Errorf("got %v", err)
	}
}

func TestParsePropertyTime(t *testing.T) {
	noon := utc(2024, 5, 1, 12, 0, 0)
	for text, want := range map[string]time.Time{
		"2024-02-29T23:59:58Z":           utc(2024, 2, 29, 23, 59, 58),
		"2024-05-01T12:00:00.123456789Z": noon,
		"2024-05-01T14:00:00+02:00":      noon,
		"2024-05-01T07:30:00-04:30":      noon,
		"2024-05-01T12:00:00":            noon,
		"2024-05-01t12:00:00z":           noon,
		"2024-05-01 12:00:00Z":           noon,
		"2024-05-01T12:00Z":              noon,
		"2024-05-01T12:00:60Z":           utc(2024, 5, 1, 12, 0, 59),
		" 2024-05-01 ":                   utc(2024, 5, 1, 0, 0, 0),
		"2024-05":                        utc(2024, 5, 1, 0, 0, 0),
		"2024":                           utc(2024, 1, 1, 0, 0, 0),
		"0001-01-01T00:00:00Z":           utc(1, 1, 1, 0, 0, 0),
		"9999-12-31T23:59:59Z":           utc(9999, 12, 31, 23, 59, 59),
	} {
		if got, ok := parsePropertyTime(text); !ok || !got.Equal(want) || got.Location() != time.UTC {
			t.Errorf("%q: got %v, %v, want %v", text, got, ok, want)
		}
	}
	for _, bad := range []string{"", "yesterday", "0000-01-01", "2024-13-01", "2024-00-01", "2024-02-30", "2023-02-29",
		"2024-05-01T25:00:00Z", "2024-05-01T12:60:00Z", "2024-05-01T12:00:61Z", "2024-05-01T12:00:00X", "2024-05-01T12:00:00+2", "2024-05-01T12:00:00+24:00",
		"2024-05-01T12:00:00.Z", "2024-05-01T12", "2024-05T12:00:00Z", "0001-01-01T00:00:00+00:01", "9999-12-31T23:59:59-00:01", "2024-5-1"} {
		if got, ok := parsePropertyTime(bad); ok {
			t.Errorf("%q: got %v", bad, got)
		}
	}
}
