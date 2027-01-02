package tests

import (
	"bytes"
	"reflect"
	"testing"
	"time"

	"github.com/xuri/excelize/v2"

	hypaxel "github.com/vensas/hypaxel/go"
)

func TestExcelizeReadsDocumentProperties(t *testing.T) {
	p := hypaxel.DocumentProperties{
		Title:          `Orders <2024> & "more"`,
		Subject:        "Subject",
		Author:         "Reporting service",
		Keywords:       "orders; export",
		Description:    "line one\nline two",
		Category:       "Reports",
		Status:         "Final",
		LastModifiedBy: "Editor",
		Created:        time.Date(2024, 5, 1, 14, 0, 0, 0, time.FixedZone("CEST", 2*60*60)),
		Modified:       time.Date(2024, 5, 2, 8, 30, 15, 0, time.UTC),
		Company:        "Example GmbH",
		Manager:        "Operations",
		Application:    "Report service",
	}
	p.SetCustom("Classification", "Internal & <private>")
	p.SetCustom("Revision", 3)
	p.SetCustom("Ratio", 0.25)
	p.SetCustom("Approved", true)
	p.SetCustom("Due", time.Date(2026, 4, 1, 0, 0, 0, 0, time.UTC))
	f := build(t, func(w *hypaxel.Writer) {
		check(t, w.SetProperties(p))
		s := addSheet(t, w, "Data")
		check(t, s.WriteRow("a", 1))
	})

	doc, err := f.GetDocProps()
	check(t, err)
	wantDoc := excelize.DocProperties{
		Category:       "Reports",
		ContentStatus:  "Final",
		Created:        "2024-05-01T12:00:00Z",
		Creator:        "Reporting service",
		Description:    "line one\nline two",
		Keywords:       "orders; export",
		LastModifiedBy: "Editor",
		Modified:       "2024-05-02T08:30:15Z",
		Subject:        "Subject",
		Title:          `Orders <2024> & "more"`,
	}
	if *doc != wantDoc {
		t.Errorf("core properties:\n got %+v\nwant %+v", *doc, wantDoc)
	}

	app, err := f.GetAppProps()
	check(t, err)
	if app.Application != "Report service" || app.Company != "Example GmbH" {
		t.Errorf("extended properties: %+v", *app)
	}

	custom, err := f.GetCustomProps()
	check(t, err)
	wantCustom := []excelize.CustomProperty{
		{Name: "Classification", Value: "Internal & <private>"},
		{Name: "Revision", Value: 3.0},
		{Name: "Ratio", Value: 0.25},
		{Name: "Approved", Value: true},
		{Name: "Due", Value: time.Date(2026, 4, 1, 0, 0, 0, 0, time.UTC)},
	}
	if !reflect.DeepEqual(custom, wantCustom) {
		t.Errorf("custom properties:\n got %#v\nwant %#v", custom, wantCustom)
	}
}

func TestExcelizeReadsNoPropertiesWhenNoneAreSet(t *testing.T) {
	f := build(t, func(w *hypaxel.Writer) {
		check(t, w.SetProperties(hypaxel.DocumentProperties{}))
		addSheet(t, w, "Data")
	})
	doc, err := f.GetDocProps()
	check(t, err)
	if *doc != (excelize.DocProperties{}) {
		t.Errorf("core properties %+v", *doc)
	}
	custom, err := f.GetCustomProps()
	check(t, err)
	if len(custom) != 0 {
		t.Errorf("custom properties %+v", custom)
	}
}

func TestReadsDocumentPropertiesWrittenByExcelize(t *testing.T) {
	f := excelize.NewFile()
	defer f.Close()
	check(t, f.SetDocProps(&excelize.DocProperties{
		Category:       "Reports",
		ContentStatus:  "Draft",
		Created:        "2024-05-01T14:00:00+02:00",
		Creator:        "Author & co",
		Description:    "Description",
		Keywords:       "k",
		LastModifiedBy: "Editor",
		Modified:       "2024-05-02T08:30:15Z",
		Subject:        "Subject",
		Title:          "Title <x>",
	}))
	check(t, f.SetAppProps(&excelize.AppProperties{Application: "excelize", Company: "Company"}))
	check(t, f.SetCustomProps(excelize.CustomProperty{Name: "Text", Value: "value"}))
	check(t, f.SetCustomProps(excelize.CustomProperty{Name: "Integer", Value: int32(7)}))
	check(t, f.SetCustomProps(excelize.CustomProperty{Name: "Number", Value: 1.5}))
	check(t, f.SetCustomProps(excelize.CustomProperty{Name: "Flag", Value: true}))
	check(t, f.SetCustomProps(excelize.CustomProperty{Name: "When", Value: time.Date(2024, 5, 3, 10, 0, 0, 0, time.UTC)}))

	data := excelizeBytes(t, f)
	r, err := hypaxel.NewReader(bytes.NewReader(data), int64(len(data)))
	check(t, err)
	p, err := r.Properties()
	check(t, err)
	want := hypaxel.DocumentProperties{
		Title:          "Title <x>",
		Subject:        "Subject",
		Author:         "Author & co",
		Keywords:       "k",
		Description:    "Description",
		Category:       "Reports",
		Status:         "Draft",
		LastModifiedBy: "Editor",
		Created:        time.Date(2024, 5, 1, 12, 0, 0, 0, time.UTC),
		Modified:       time.Date(2024, 5, 2, 8, 30, 15, 0, time.UTC),
		Company:        "Company",
		Application:    "excelize",
		Custom: []hypaxel.CustomProperty{
			{Name: "Text", Value: "value"},
			{Name: "Integer", Value: 7.0},
			{Name: "Number", Value: 1.5},
			{Name: "Flag", Value: true},
			{Name: "When", Value: time.Date(2024, 5, 3, 10, 0, 0, 0, time.UTC)},
		},
	}
	if !reflect.DeepEqual(p, want) {
		t.Errorf("properties:\n got %+v\nwant %+v", p, want)
	}
}
