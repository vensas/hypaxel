package hypaxel

import (
	"fmt"
	"math"
	"slices"
	"strings"
	"time"
	"unicode/utf8"
)

// DocumentProperties holds the core, extended and custom document properties of a workbook,
// which file managers, SharePoint and search show.
//
// Set them with [Writer.SetProperties] and read them with [Reader.Properties]. An empty string
// or a zero [time.Time] means that the field is not set: it is not written, and a workbook
// without any property gets no properties parts at all, so its output does not change. Dates are
// only written when set; the Writer never stamps the current time, so the same input gives the
// same file.
type DocumentProperties struct {
	// Title is dc:title.
	Title string
	// Subject is dc:subject.
	Subject string
	// Author is dc:creator.
	Author string
	// Keywords is cp:keywords.
	Keywords string
	// Description is dc:description, shown as comments.
	Description string
	// Category is cp:category.
	Category string
	// Status is cp:contentStatus.
	Status string
	// LastModifiedBy is cp:lastModifiedBy.
	LastModifiedBy string
	// Created is dcterms:created. It is written in UTC to the second.
	Created time.Time
	// Modified is dcterms:modified. It is written in UTC to the second.
	Modified time.Time
	// Company is the extended property Company.
	Company string
	// Manager is the extended property Manager.
	Manager string
	// Application is the extended property Application.
	Application string
	// Custom holds the custom properties in file order. Names are unique, ignoring case.
	Custom []CustomProperty
}

// CustomProperty is a named custom document property.
type CustomProperty struct {
	Name string
	// Value is a string, a float64, a bool or a time.Time. When writing, the other integer and
	// float types are accepted as numbers too; numbers are stored as doubles (vt:r8), and times
	// in UTC to the second (vt:filetime).
	Value any
}

// SetCustom adds a custom property, or replaces the value of the one with this name, ignoring
// case.
func (p *DocumentProperties) SetCustom(name string, value any) {
	for i := range p.Custom {
		if strings.EqualFold(p.Custom[i].Name, name) {
			p.Custom[i].Value = value
			return
		}
	}
	p.Custom = append(p.Custom, CustomProperty{Name: name, Value: value})
}

// CustomValue returns the value of the custom property with this name, ignoring case, and
// false if there is none.
func (p DocumentProperties) CustomValue(name string) (any, bool) {
	for i := range p.Custom {
		if strings.EqualFold(p.Custom[i].Name, name) {
			return p.Custom[i].Value, true
		}
	}
	return nil, false
}

// IsZero reports whether no property is set.
func (p DocumentProperties) IsZero() bool {
	return !p.hasCore() && !p.hasExtended() && len(p.Custom) == 0
}

// coreText lists the text elements of docProps/core.xml in the order they are written.
func (p *DocumentProperties) coreText() [8]struct{ name, value string } {
	return [8]struct{ name, value string }{
		{"dc:title", p.Title},
		{"dc:subject", p.Subject},
		{"dc:creator", p.Author},
		{"cp:keywords", p.Keywords},
		{"dc:description", p.Description},
		{"cp:lastModifiedBy", p.LastModifiedBy},
		{"cp:category", p.Category},
		{"cp:contentStatus", p.Status},
	}
}

// extendedText lists the elements of docProps/app.xml in the order they are written.
func (p *DocumentProperties) extendedText() [3]struct{ name, value string } {
	return [3]struct{ name, value string }{
		{"Application", p.Application},
		{"Manager", p.Manager},
		{"Company", p.Company},
	}
}

func (p *DocumentProperties) hasCore() bool {
	for _, e := range p.coreText() {
		if e.value != "" {
			return true
		}
	}
	return !p.Created.IsZero() || !p.Modified.IsZero()
}

func (p *DocumentProperties) hasExtended() bool {
	for _, e := range p.extendedText() {
		if e.value != "" {
			return true
		}
	}
	return false
}

// maxPropertyName is the longest custom property name Excel accepts, in characters.
const maxPropertyName = 255

// normalized checks what the Writer cannot store and returns a copy with the dates in UTC to the
// second and the custom numbers as float64: text that is not valid UTF-8 or holds characters
// XML 1.0 cannot hold, custom property names that are empty, longer than 255 characters or
// repeated (ignoring case), values of other types, numbers that are not finite and dates
// outside the years 1 to 9999.
func (p *DocumentProperties) normalized() (DocumentProperties, error) {
	n := *p
	for _, e := range p.coreText() {
		if err := checkPropertyText(e.value); err != nil {
			return n, err
		}
	}
	for _, e := range p.extendedText() {
		if err := checkPropertyText(e.value); err != nil {
			return n, err
		}
	}
	var err error
	if !p.Created.IsZero() {
		if n.Created, err = propertyTime(p.Created); err != nil {
			return n, err
		}
	}
	if !p.Modified.IsZero() {
		if n.Modified, err = propertyTime(p.Modified); err != nil {
			return n, err
		}
	}
	n.Custom = slices.Clone(p.Custom)
	seen := make(map[string]struct{}, len(p.Custom))
	for i := range n.Custom {
		c := &n.Custom[i]
		if c.Name == "" || utf8.RuneCountInString(c.Name) > maxPropertyName {
			return n, fmt.Errorf("%w: a custom property name must have 1 to %d characters", ErrInvalidArgument, maxPropertyName)
		}
		if err := checkPropertyText(c.Name); err != nil {
			return n, err
		}
		folded := strings.ToLower(c.Name)
		if _, dup := seen[folded]; dup {
			return n, fmt.Errorf("%w: custom property names must be unique, ignoring case: %q", ErrInvalidArgument, c.Name)
		}
		seen[folded] = struct{}{}
		if c.Value, err = customValue(c.Name, c.Value); err != nil {
			return n, err
		}
	}
	return n, nil
}

// customValue converts a custom property value to string, float64, bool or time.Time.
func customValue(name string, value any) (any, error) {
	var f float64
	switch v := value.(type) {
	case string:
		return v, checkPropertyText(v)
	case bool:
		return v, nil
	case time.Time:
		return propertyTime(v)
	case float64:
		f = v
	case float32:
		f = float64(v)
	case int:
		f = float64(v)
	case int8:
		f = float64(v)
	case int16:
		f = float64(v)
	case int32:
		f = float64(v)
	case int64:
		f = float64(v)
	case uint:
		f = float64(v)
	case uint8:
		f = float64(v)
	case uint16:
		f = float64(v)
	case uint32:
		f = float64(v)
	case uint64:
		f = float64(v)
	default:
		return nil, fmt.Errorf("%w: custom property %q has a value of type %T; use a string, a number, a bool or a time.Time", ErrInvalidArgument, name, value)
	}
	if math.IsNaN(f) || math.IsInf(f, 0) {
		return nil, fmt.Errorf("%w: custom property %q: a number must be finite", ErrInvalidArgument, name)
	}
	return f, nil
}

// propertyTime returns t in UTC without fractions of a second.
func propertyTime(t time.Time) (time.Time, error) {
	t = t.UTC().Truncate(time.Second)
	if t.Year() < 1 || t.Year() > 9999 {
		return t, fmt.Errorf("%w: a property date must lie in the years 1 to 9999", ErrInvalidArgument)
	}
	return t, nil
}

// checkPropertyText rejects text that is not valid UTF-8 or holds a control character other
// than tab, line feed and carriage return, or U+FFFE or U+FFFF.
func checkPropertyText(s string) error {
	valid := utf8.ValidString(s)
	for _, r := range s {
		if !valid || r < 0x20 && r != '\t' && r != '\n' && r != '\r' || r == 0xFFFE || r == 0xFFFF {
			return fmt.Errorf("%w: document property text contains a character that XML cannot hold: %q", ErrInvalidArgument, s)
		}
	}
	return nil
}

// propertyParts records which document property parts a workbook has.
type propertyParts struct {
	core, extended, custom bool
}

func (p *DocumentProperties) parts() propertyParts {
	if p == nil {
		return propertyParts{}
	}
	return propertyParts{core: p.hasCore(), extended: p.hasExtended(), custom: len(p.Custom) > 0}
}

const (
	w3cdtfLayout = "2006-01-02T15:04:05Z"
	customFmtID  = "{D5CDD505-2E9C-101B-9397-08002B2CF9AE}"
)

func (p *DocumentProperties) appendCore(x []byte) []byte {
	x = append(x, xmlDeclaration...)
	x = append(x, `<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" xmlns:dcmitype="http://purl.org/dc/dcmitype/" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">`...)
	for _, e := range p.coreText() {
		if e.value != "" {
			x = appendPropertyElement(x, e.name, e.value)
		}
	}
	for _, e := range [2]struct {
		name  string
		value time.Time
	}{{"dcterms:created", p.Created}, {"dcterms:modified", p.Modified}} {
		if !e.value.IsZero() {
			x = append(x, '<')
			x = append(x, e.name...)
			x = append(x, ` xsi:type="dcterms:W3CDTF">`...)
			x = e.value.AppendFormat(x, w3cdtfLayout)
			x = append(x, "</"...)
			x = append(x, e.name...)
			x = append(x, '>')
		}
	}
	return append(x, "</cp:coreProperties>"...)
}

func (p *DocumentProperties) appendExtended(x []byte) []byte {
	x = append(x, xmlDeclaration...)
	x = append(x, `<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/extended-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">`...)
	for _, e := range p.extendedText() {
		if e.value != "" {
			x = appendPropertyElement(x, e.name, e.value)
		}
	}
	return append(x, "</Properties>"...)
}

// appendCustom writes the custom properties, whose values normalized has converted.
func (p *DocumentProperties) appendCustom(x []byte) []byte {
	x = append(x, xmlDeclaration...)
	x = append(x, `<Properties xmlns="http://schemas.openxmlformats.org/officeDocument/2006/custom-properties" xmlns:vt="http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes">`...)
	for i, c := range p.Custom {
		x = append(x, `<property fmtid="`+customFmtID+`" pid="`...)
		x = appendUint(x, uint64(i+2))
		x = append(x, `" name="`...)
		x = appendPropertyText(x, c.Name)
		x = append(x, `">`...)
		switch v := c.Value.(type) {
		case string:
			x = appendPropertyElement(x, "vt:lpwstr", v)
		case float64:
			x = append(x, "<vt:r8>"...)
			x = appendFloat(x, v, 64)
			x = append(x, "</vt:r8>"...)
		case bool:
			if v {
				x = append(x, "<vt:bool>true</vt:bool>"...)
			} else {
				x = append(x, "<vt:bool>false</vt:bool>"...)
			}
		case time.Time:
			x = append(x, "<vt:filetime>"...)
			x = v.AppendFormat(x, w3cdtfLayout)
			x = append(x, "</vt:filetime>"...)
		}
		x = append(x, "</property>"...)
	}
	return append(x, "</Properties>"...)
}

// appendPropertyText escapes XML specials only: property text is not subject to Excel's
// _xHHHH_ escapes, and normalized has rejected the characters XML cannot hold. Tab, line feed
// and carriage return are written as references, so that they survive in attribute values
// (custom property names).
func appendPropertyText(x []byte, s string) []byte {
	for i := 0; i < len(s); i++ {
		switch c := s[i]; c {
		case '&':
			x = append(x, "&amp;"...)
		case '<':
			x = append(x, "&lt;"...)
		case '>':
			x = append(x, "&gt;"...)
		case '"':
			x = append(x, "&quot;"...)
		case '\t':
			x = append(x, "&#9;"...)
		case '\n':
			x = append(x, "&#10;"...)
		case '\r':
			x = append(x, "&#13;"...)
		default:
			x = append(x, c)
		}
	}
	return x
}

func appendPropertyElement(x []byte, name, text string) []byte {
	x = append(x, '<')
	x = append(x, name...)
	x = append(x, '>')
	x = appendPropertyText(x, text)
	x = append(x, "</"...)
	x = append(x, name...)
	return append(x, '>')
}
