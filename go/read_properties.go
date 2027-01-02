package hypaxel

import (
	"math"
	"slices"
	"strconv"
	"strings"
	"time"
)

const (
	// maxCustomProperties is the most custom properties read from one workbook.
	maxCustomProperties = 10_000
	// maxPropertyBytes is the most text read from the property parts together.
	maxPropertyBytes = 16 << 20
)

// Properties returns the workbook's core, extended and custom document properties.
//
// The property parts are read on each call; opening the Reader and reading rows do not touch
// them. They are found through the package relationships, in Transitional and Strict Open XML,
// and otherwise at their usual names. A workbook without them, or without some of them, gives
// empty fields rather than an error, and so does an empty element. Dates are returned in UTC; a
// date that cannot be parsed is left at the zero time, while a custom date property is returned
// as text instead. Custom values are a string, a float64 (integer types included), a bool or a
// time.Time; values of other types, such as vectors and blobs, are left out. A property part
// that exists but is damaged fails with [ErrMalformed] in a [*ReadError] naming the part, and
// more than 16 MiB of text or 10,000 custom properties with [ErrLimitExceeded].
func (r *Reader) Properties() (DocumentProperties, error) {
	var p DocumentProperties
	rels, err := r.relationships("_rels/.rels")
	if err != nil {
		return p, err
	}
	find := func(fallback string, kinds ...string) string {
		for i := range rels {
			for _, kind := range kinds {
				if rels[i].is(kind) {
					return rels[i].target
				}
			}
		}
		return fallback
	}
	parts := [3]string{
		find("docProps/core.xml", "core-properties"),
		find("docProps/app.xml", "extended-properties", "extendedProperties"),
		find("docProps/custom.xml", "custom-properties", "customProperties"),
	}
	budget := maxPropertyBytes
	for i, part := range parts {
		if r.find(part) == nil {
			continue
		}
		x, rc, err := r.open(part)
		if err != nil {
			return p, err
		}
		switch i {
		case 0:
			err = readPropertyChildren(x, &budget, coreProperties, p.setCore)
		case 1:
			err = readPropertyChildren(x, &budget, extendedProperties, func(name, text string) {
				switch name {
				case "Company":
					p.Company = text
				case "Manager":
					p.Manager = text
				case "Application":
					p.Application = text
				}
			})
		default:
			err = readCustomProperties(x, &p, &budget)
		}
		rc.Close()
		if err != nil {
			return DocumentProperties{}, err
		}
	}
	return p, nil
}

// The children of the root element read from docProps/core.xml and docProps/app.xml.
var (
	coreProperties     = []string{"title", "subject", "creator", "keywords", "description", "lastModifiedBy", "category", "contentStatus", "created", "modified"}
	extendedProperties = []string{"Company", "Manager", "Application"}
)

func (p *DocumentProperties) setCore(name, text string) {
	switch name {
	case "title":
		p.Title = text
	case "subject":
		p.Subject = text
	case "creator":
		p.Author = text
	case "keywords":
		p.Keywords = text
	case "description":
		p.Description = text
	case "lastModifiedBy":
		p.LastModifiedBy = text
	case "category":
		p.Category = text
	case "contentStatus":
		p.Status = text
	case "created":
		p.Created, _ = parsePropertyTime(text)
	case "modified":
		p.Modified, _ = parsePropertyTime(text)
	}
}

func takePropertyBudget(x *xmlReader, budget *int, n int) error {
	if *budget -= n; *budget < 0 {
		return partError(x.part, ErrLimitExceeded, "the document properties hold more than %d bytes of text", maxPropertyBytes)
	}
	return nil
}

// readPropertyChildren reads the text of the children of the root element with a wanted local
// name and passes the name and the text of those that are not empty or white space to visit.
// Other elements, such as the heading pairs of docProps/app.xml, are skipped.
func readPropertyChildren(x *xmlReader, budget *int, wanted []string, visit func(name, text string)) error {
	var text []byte
	for {
		ev, err := x.next()
		if err != nil {
			return err
		}
		switch {
		case ev == xmlEOF:
			return nil
		case ev != xmlStart || x.depth == 1:
			continue
		case x.depth > 2 || !slices.Contains(wanted, string(x.name)):
			if err := x.skipElement(); err != nil {
				return err
			}
			continue
		}
		name := string(x.name)
		if text, err = x.readText(text[:0], false); err != nil {
			return err
		}
		if err := takePropertyBudget(x, budget, len(text)); err != nil {
			return err
		}
		// LibreOffice writes empty elements for fields that are not set.
		if s := string(text); strings.TrimSpace(s) != "" {
			visit(name, s)
		}
	}
}

// readCustomProperties reads the property elements of docProps/custom.xml.
func readCustomProperties(x *xmlReader, p *DocumentProperties, budget *int) error {
	var text []byte
	for {
		ev, err := x.next()
		if err != nil {
			return err
		}
		if ev == xmlEOF {
			return nil
		}
		if ev != xmlStart || x.depth == 1 {
			continue
		}
		if x.depth > 2 || string(x.name) != "property" {
			if err := x.skipElement(); err != nil {
				return err
			}
			continue
		}
		var name string
		if raw, ok := attr(x.attrs, "name"); ok {
			out, msg := decodeText(nil, raw, true, false)
			if msg != "" {
				return x.malformed("%s", msg)
			}
			name = string(out)
		}
		// The value is the property's one child element.
		var value any
		for x.depth == 2 {
			ev, err := x.next()
			if err != nil {
				return err
			}
			if ev == xmlEOF {
				return x.unexpectedEOF()
			}
			if ev != xmlStart && ev != xmlEmpty {
				continue
			}
			kind := string(x.name)
			text = text[:0]
			if ev == xmlStart {
				if text, err = x.readText(text, false); err != nil {
					return err
				}
			}
			if err := takePropertyBudget(x, budget, len(text)+len(name)); err != nil {
				return err
			}
			if value == nil {
				value = parseCustomValue(kind, string(text))
			}
		}
		if value == nil || name == "" {
			continue
		}
		if i := customIndex(p.Custom, name); i >= 0 {
			p.Custom[i].Value = value
			continue
		}
		if len(p.Custom) >= maxCustomProperties {
			return partError(x.part, ErrLimitExceeded, "the workbook has more than %d custom properties", maxCustomProperties)
		}
		p.Custom = append(p.Custom, CustomProperty{Name: name, Value: value})
	}
}

func customIndex(custom []CustomProperty, name string) int {
	for i := range custom {
		if strings.EqualFold(custom[i].Name, name) {
			return i
		}
	}
	return -1
}

// parseCustomValue converts a vt: value. Types without a counterpart (vectors, blobs, currency,
// errors) give nil, and the property is left out.
func parseCustomValue(kind, text string) any {
	switch kind {
	case "lpwstr", "lpstr", "bstr":
		return text
	case "i1", "i2", "i4", "i8", "int", "ui1", "ui2", "ui4", "ui8", "uint", "r4", "r8", "decimal":
		s := strings.TrimSpace(text)
		if strings.ContainsAny(s, "xX_") {
			return nil
		}
		n, err := strconv.ParseFloat(s, 64)
		if err != nil || math.IsInf(n, 0) || math.IsNaN(n) {
			return nil
		}
		return n
	case "bool":
		switch strings.TrimSpace(text) {
		case "true", "1":
			return true
		case "false", "0":
			return false
		}
		return nil
	case "filetime", "date":
		if t, ok := parsePropertyTime(text); ok {
			return t
		}
		return text
	}
	return nil
}

// parsePropertyTime parses a W3CDTF date as the property parts store it: 2024-05-01T12:30:00Z,
// with optional fractional seconds (dropped) and a Z, +hh:mm or -hh:mm offset (a missing offset
// is read as UTC), or a date alone, a year and month, or a year. The result is in UTC and lies
// in the years 1 to 9999.
func parsePropertyTime(text string) (time.Time, bool) {
	s := strings.TrimSpace(text)
	num := func(from, n int) (int, bool) {
		if from+n > len(s) {
			return 0, false
		}
		v := 0
		for i := from; i < from+n; i++ {
			if !isDigit(s[i]) {
				return 0, false
			}
			v = v*10 + int(s[i]-'0')
		}
		return v, true
	}
	at := func(i int) byte {
		if i < len(s) {
			return s[i]
		}
		return 0
	}
	year, ok := num(0, 4)
	if !ok {
		return time.Time{}, false
	}
	month, day, pos := 1, 1, 4
	if at(pos) == '-' {
		if month, ok = num(5, 2); !ok {
			return time.Time{}, false
		}
		pos = 7
		if at(pos) == '-' {
			if day, ok = num(8, 2); !ok {
				return time.Time{}, false
			}
			pos = 10
		}
	}
	hour, minute, second, offset := 0, 0, 0, 0
	if c := at(pos); pos == 10 && (c == 'T' || c == 't' || c == ' ') {
		if hour, ok = num(11, 2); !ok || at(13) != ':' {
			return time.Time{}, false
		}
		if minute, ok = num(14, 2); !ok {
			return time.Time{}, false
		}
		pos = 16
		if at(pos) == ':' {
			if second, ok = num(17, 2); !ok {
				return time.Time{}, false
			}
			pos = 19
			if at(pos) == '.' {
				pos++
				start := pos
				for pos < len(s) && isDigit(s[pos]) {
					pos++
				}
				if pos == start {
					return time.Time{}, false
				}
			}
		}
		switch c := at(pos); {
		case pos == len(s):
		case c == 'Z' || c == 'z':
			pos++
		case c == '+' || c == '-':
			oh, ok1 := num(pos+1, 2)
			om, ok2 := num(pos+4, 2)
			if !ok1 || !ok2 || at(pos+3) != ':' || oh > 23 || om > 59 {
				return time.Time{}, false
			}
			offset = oh*60 + om
			if c == '-' {
				offset = -offset
			}
			pos += 6
		default:
			return time.Time{}, false
		}
	}
	if pos != len(s) {
		return time.Time{}, false
	}
	// 24:00:00 is not accepted; a leap second (:60) is read as :59.
	if second > 60 {
		return time.Time{}, false
	}
	second = min(second, 59)
	if year < 1 || month < 1 || month > 12 || day < 1 || hour > 23 || minute > 59 {
		return time.Time{}, false
	}
	if day > time.Date(year, time.Month(month)+1, 0, 0, 0, 0, 0, time.UTC).Day() {
		return time.Time{}, false
	}
	t := time.Date(year, time.Month(month), day, hour, minute, second, 0, time.UTC).Add(-time.Duration(offset) * time.Minute)
	if t.Year() < 1 || t.Year() > 9999 {
		return time.Time{}, false
	}
	return t, true
}
