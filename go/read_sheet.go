package hypaxel

import (
	"bytes"
	"io"
	"iter"
	"slices"
	"strconv"
	"unicode/utf8"
)

type cellType uint8

const (
	cellNumber cellType = iota
	cellShared
	cellFormulaString
	cellInlineString
	cellBool
	cellError
	cellISODate
	cellUnknown
)

func parseCellType(t []byte) cellType {
	switch string(t) {
	case "n":
		return cellNumber
	case "s":
		return cellShared
	case "str":
		return cellFormulaString
	case "inlineStr":
		return cellInlineString
	case "b":
		return cellBool
	case "e":
		return cellError
	case "d":
		return cellISODate
	}
	return cellUnknown
}

type rawCell struct {
	num    float64
	column uint32
	// Byte offsets into the row's text, or start is the index into the shared string table.
	start  uint32
	end    uint32
	kind   ValueKind
	date   DateKind
	shared bool
}

const (
	rowsBeforeData uint8 = iota
	rowsInData
	rowsDone
)

// Rows streams the rows of one worksheet, front to back, like a [bufio.Scanner]:
//
//	rows, err := r.Rows("Orders")
//	if err != nil {
//		return err
//	}
//	defer rows.Close()
//	for rows.Next() {
//		row := rows.Row()
//		fmt.Println(row.Index(), row.Get(1))
//	}
//	return rows.Err()
//
// A Rows is not safe for concurrent use; open one per goroutine. With [WithConcurrentInflate]
// (the default), a goroutine decompresses the sheet ahead of the parser; it stops when Next
// returns false or Close is called, and is stopped by the garbage collector for a Rows that
// is dropped without either. Call Close when stopping early.
type Rows struct {
	x          *xmlReader
	rc         io.ReadCloser
	styles     []DateKind
	row        Row
	layout     SheetLayout
	scratch    []byte
	state      uint8
	emptyRows  bool
	maxRowText int
	layoutRead bool
	previous   uint32
	layoutErr  error
	err        error
}

// Next advances to the next row that holds at least one value; rows that are missing from the
// file or only carry formatting are skipped. With [WithEmptyRows], rows that the file stores
// without values are returned as well. It returns false at the end of the sheet or on an error,
// and closes the Rows then.
func (r *Rows) Next() bool {
	if r.state == rowsDone {
		return false
	}
	ok, err := r.advance()
	if err != nil {
		r.err = err
		r.finish()
		return false
	}
	if !ok {
		r.finish()
	}
	return ok
}

// Layout returns the column widths and outline settings of the sheet. They precede the rows in
// the file, so Layout can be called before the first Next and reads nothing extra. An error
// while reading them stops the Rows, and Err reports it as well. On a sheet without rows that
// includes a damaged worksheet entry, which is verified at its end. Once read, the layout stays
// available, also after the last row, after Close and after an error in a later row. Layout
// returns [ErrRowsClosed] if the Rows was closed before the layout was read.
func (r *Rows) Layout() (*SheetLayout, error) {
	if r.state == rowsBeforeData {
		if err := r.readHeader(); err != nil {
			r.err = err
			r.finish()
		}
	}
	switch {
	case r.layoutRead:
		return &r.layout, nil
	case r.layoutErr != nil:
		return &r.layout, r.layoutErr
	}
	return &r.layout, ErrRowsClosed
}

// readHeader reads the worksheet up to its rows and records whether the layout is complete. On a
// sheet without rows it also verifies the rest of the entry, so that Layout and Next report a
// damaged entry alike, whichever is called first.
func (r *Rows) readHeader() error {
	err := r.findSheetData()
	if err == nil && r.state == rowsDone {
		r.finish()
		err = r.err
	}
	r.layoutRead, r.layoutErr = err == nil, err
	return err
}

// Row returns the current row. It is overwritten by the next call to Next; the strings and
// values taken from it stay valid.
func (r *Rows) Row() *Row {
	return &r.row
}

// Err returns the error that stopped Next, if any.
func (r *Rows) Err() error {
	return r.err
}

// Close releases the worksheet stream. It is not needed after Next has returned false, and
// may be called more than once.
func (r *Rows) Close() error {
	if r.rc != nil {
		r.state = rowsDone
		r.rc.Close()
		r.rc = nil
	}
	return nil
}

// All returns an iterator over the remaining rows, for use with range. The *Row is reused
// between iterations. After the last row, a final iteration yields the error that stopped
// reading, if any. The Rows is closed when the loop ends.
func (r *Rows) All() iter.Seq2[*Row, error] {
	return func(yield func(*Row, error) bool) {
		defer r.Close()
		for r.Next() {
			if !yield(&r.row, nil) {
				return
			}
		}
		if r.err != nil {
			yield(nil, r.err)
		}
	}
}

// finish reads the rest of the ZIP entry, so that its size and CRC-32 are verified, and closes it.
func (r *Rows) finish() {
	if r.rc == nil {
		return
	}
	if r.err == nil && !r.x.eof {
		if _, err := io.Copy(io.Discard, r.rc); err != nil {
			r.err = sourceError(r.x.part, err)
		}
	}
	r.Close()
}

func (r *Rows) advance() (bool, error) {
	x := r.x
	for {
		switch r.state {
		case rowsDone:
			return false, nil
		case rowsBeforeData:
			if err := r.readHeader(); err != nil {
				return false, err
			}
			continue
		}
		ev, err := x.next()
		if err != nil {
			return false, err
		}
		switch ev {
		case xmlStart, xmlEmpty:
			if string(x.name) != "row" {
				if ev == xmlStart {
					if err := x.skipElement(); err != nil {
						return false, err
					}
				}
				continue
			}
		case xmlEnd, xmlEOF:
			r.state = rowsDone
			continue
		default:
			continue
		}
		number := r.previous + 1
		var props rowProps
		hasNumber := false
		for it := (attrIter{x.attrs}); ; {
			name, value, ok := it.next()
			if !ok {
				break
			}
			switch string(name) {
			case "r":
				if hasNumber {
					continue
				}
				hasNumber = true
				if number, ok = parseUint32(value); !ok {
					return false, x.malformed("a row has an invalid r attribute")
				}
			case "outlineLevel":
				props.outlineLevel = parseOutlineLevel(value)
			case "hidden":
				props.hidden = isTrue(value)
			case "collapsed":
				props.collapsed = isTrue(value)
			case "ht":
				props.height, props.hasHeight = parseMeasure(value)
			}
		}
		if number < 1 || number > MaxRows {
			return false, x.malformed("a row's r attribute %d is outside 1..1048576", number)
		}
		r.previous = number
		if ev == xmlEmpty && !r.emptyRows {
			continue
		}
		r.row.index = int(number)
		r.row.props = props
		if ev == xmlEmpty {
			r.row.cells = r.row.cells[:0]
			r.row.text = r.row.text[:0]
		} else if err := r.readCells(); err != nil {
			return false, err
		}
		if r.emptyRows || len(r.row.cells) > 0 {
			return true, nil
		}
	}
}

func (r *Rows) findSheetData() error {
	x := r.x
	for {
		ev, err := x.next()
		if err != nil {
			return err
		}
		if ev == xmlEOF {
			r.state = rowsDone
			return nil
		}
		if ev != xmlStart && ev != xmlEmpty {
			continue
		}
		descend := false
		switch string(x.name) {
		case "sheetData":
			r.state = rowsInData
			if ev == xmlEmpty {
				r.state = rowsDone
			}
			return nil
		case "worksheet", "dialogsheet", "macrosheet", "sheetPr", "cols":
			descend = true
		case "outlinePr":
			raw, _ := attr(x.attrs, "summaryBelow")
			below := string(trimSpace(raw))
			r.layout.OutlineSummaryAbove = below == "0" || below == "false"
		case "sheetFormatPr":
			raw, _ := attr(x.attrs, "outlineLevelRow")
			r.layout.RowOutlineLevels = int(parseOutlineLevel(raw))
		case "col":
			if err := r.readColumn(); err != nil {
				return err
			}
		}
		if ev == xmlStart && !descend {
			if err := x.skipElement(); err != nil {
				return err
			}
		}
	}
}

func (r *Rows) readColumn() error {
	var first, last uint32
	var width float64
	var hasFirst, hasLast, hasWidth, hidden bool
	for it := (attrIter{r.x.attrs}); ; {
		name, value, ok := it.next()
		if !ok {
			break
		}
		switch string(name) {
		case "min":
			first, hasFirst = parseUint32(value)
		case "max":
			last, hasLast = parseUint32(value)
		case "width":
			width, hasWidth = parseMeasure(value)
		case "hidden":
			hidden = isTrue(value)
		}
	}
	if !hasFirst || !hasLast || !hasWidth && !hidden {
		return nil
	}
	last = min(last, MaxColumns)
	if first < 1 || first > last {
		return nil
	}
	if len(r.layout.ColumnWidths) >= MaxColumns {
		return r.x.malformed("the sheet defines more than 16384 column ranges")
	}
	r.layout.ColumnWidths = append(r.layout.ColumnWidths, ColumnWidth{FirstColumn: int(first) - 1, LastColumn: int(last) - 1, Width: width, HasWidth: hasWidth, Hidden: hidden})
	return nil
}

func (r *Rows) rowTextError() error {
	return partError(r.x.part, ErrLimitExceeded, "row index %d holds more than %d bytes of text (see WithMaxRowTextBytes)", r.row.index-1, r.maxRowText)
}

func (r *Rows) readCells() error {
	x := r.x
	row := &r.row
	row.cells = row.cells[:0]
	row.text = row.text[:0]
	row.strValid = false
	column := uint32(0)
	sorted := true
	for {
		var c cellTag
		ev, ok := c.parse(x)
		if !ok {
			var err error
			if ev, err = x.next(); err != nil {
				return err
			}
			switch ev {
			case xmlStart, xmlEmpty:
				if string(x.name) != "c" {
					if ev == xmlStart {
						if err := x.skipElement(); err != nil {
							return err
						}
					}
					continue
				}
				c.attributes(x.attrs)
			case xmlEnd:
				if !sorted {
					sortCells(row)
				}
				return nil
			case xmlEOF:
				return x.unexpectedEOF()
			default:
				continue
			}
		}
		reference, typ, style, hasReference := c.reference, c.typ, c.style, c.hasReference
		next := column + 1
		if hasReference {
			next = parseColumn(reference)
		}
		if next < 1 || next > MaxColumns {
			return x.malformed("row index %d has a cell with an invalid reference", row.index-1)
		}
		ct := cellNumber
		if typ != nil {
			if ct = parseCellType(typ); ct == cellUnknown {
				return x.malformed("row index %d has a cell with an unknown type", row.index-1)
			}
		}
		var styleIndex uint32
		if style != nil {
			styleIndex, _ = parseDigits(style)
		}
		if next <= column {
			sorted = false
		}
		column = next
		if ev == xmlEmpty {
			continue
		}
		cell, ok, err := r.readCell(ct, styleIndex)
		if err != nil {
			return err
		}
		if ok {
			if len(row.cells) >= MaxColumns {
				return x.malformed("row index %d has more than 16384 cells", row.index-1)
			}
			cell.column = column
			row.cells = append(row.cells, cell)
		}
		if len(row.text) > r.maxRowText {
			return r.rowTextError()
		}
	}
}

// cellTag holds the raw attributes of a <c> start tag, valid until the parser advances.
type cellTag struct {
	reference, typ, style []byte
	hasReference          bool
}

func (c *cellTag) set(name, value []byte) {
	switch string(localName(name)) {
	case "r":
		c.reference, c.hasReference = value, true
	case "t":
		c.typ = value
	case "s":
		c.style = value
	}
}

func (c *cellTag) attributes(attrs []byte) {
	for it := (attrIter{attrs}); ; {
		name, value, ok := it.next()
		if !ok {
			return
		}
		c.set(name, value)
	}
}

// parse reads an unprefixed <c> start tag in a single pass over the buffered input, the shape
// nearly every cell has. It consumes nothing and returns false when the input has another
// shape or the tag is not completely buffered; the caller then uses the general parser.
func (c *cellTag) parse(x *xmlReader) (xmlEvent, bool) {
	b := x.buf[x.pos:x.end]
	if len(b) < 3 || b[0] != '<' || b[1] != 'c' || !(isXMLSpace(b[2]) || b[2] == '>' || b[2] == '/') {
		return 0, false
	}
	for i := 2; ; {
		for i < len(b) && isXMLSpace(b[i]) {
			i++
		}
		if i >= len(b) {
			return 0, false
		}
		switch b[i] {
		case '>':
			x.pos += i + 1
			x.depth++
			return xmlStart, true
		case '/':
			if i+1 < len(b) && b[i+1] == '>' {
				x.pos += i + 2
				return xmlEmpty, true
			}
			return 0, false
		}
		start := i
		for i < len(b) && b[i] != '=' && !isXMLSpace(b[i]) {
			i++
		}
		name := b[start:i]
		for i < len(b) && isXMLSpace(b[i]) {
			i++
		}
		if i >= len(b) || b[i] != '=' {
			return 0, false
		}
		i++
		for i < len(b) && isXMLSpace(b[i]) {
			i++
		}
		if i >= len(b) || (b[i] != '"' && b[i] != '\'') {
			return 0, false
		}
		end := indexByte(b[i+1:], b[i])
		if end < 0 {
			return 0, false
		}
		if !bytes.HasPrefix(name, []byte("xmlns")) {
			c.set(name, b[i+1:i+1+end])
		}
		i += end + 2
	}
}

// sortCells orders cells by column; of cells with the same column, the last one wins.
func sortCells(row *Row) {
	slices.SortStableFunc(row.cells, func(a, b rawCell) int { return int(a.column) - int(b.column) })
	out := row.cells[:0]
	for _, c := range row.cells {
		if n := len(out); n > 0 && out[n-1].column == c.column {
			out[n-1] = c
		} else {
			out = append(out, c)
		}
	}
	row.cells = out
}

// readCell reads the children of a <c> element up to its end tag.
func (r *Rows) readCell(ct cellType, style uint32) (rawCell, bool, error) {
	x := r.x
	row := &r.row
	isText := ct == cellFormulaString || ct == cellInlineString || ct == cellError
	textStart := len(row.text)
	hasValue := false
	r.scratch = r.scratch[:0]
	var raw []byte
	for {
		var name string
		if x.consume("</c>") {
			x.depth--
			break
		} else if x.consume("<v>") {
			x.depth++
			name = "v"
		} else if x.consume("<is>") {
			x.depth++
			name = "is"
		} else {
			ev, err := x.next()
			if err != nil {
				return rawCell{}, false, err
			}
			if ev == xmlEnd {
				break
			}
			if ev == xmlEOF {
				return rawCell{}, false, x.unexpectedEOF()
			}
			if ev != xmlStart {
				continue
			}
			name = string(x.name)
		}
		var err error
		switch name {
		case "v":
			hasValue = true
			if isText {
				if row.text, err = x.readText(row.text, true); err != nil {
					return rawCell{}, false, err
				}
				continue
			}
			var text []byte
			var ok bool
			b := x.buf[x.pos:x.end]
			if lt := indexByte(b, '<'); lt >= 0 && len(b) >= lt+4 && string(b[lt:lt+4]) == "</v>" {
				text, ok = b[:lt], true
				x.pos += lt + 4
				x.depth--
			} else if text, ok, err = x.rawText(); err != nil {
				return rawCell{}, false, err
			}
			if ok {
				// Copied, because reading the end tag may refill the parser's buffer.
				if bytes.IndexByte(text, '&') >= 0 {
					var msg string
					if r.scratch, msg = decodeText(r.scratch[:0], text, true, false); msg != "" {
						return rawCell{}, false, x.malformed("%s", msg)
					}
				} else {
					r.scratch = append(r.scratch[:0], text...)
				}
				raw = r.scratch
				continue
			}
			if r.scratch, err = x.readText(r.scratch[:0], false); err != nil {
				return rawCell{}, false, err
			}
			raw = r.scratch
		case "is":
			if ct != cellInlineString {
				if err := x.skipElement(); err != nil {
					return rawCell{}, false, err
				}
				continue
			}
			hasValue = true
			if row.text, err = readRichText(x, row.text, "is", r.maxRowText); err != nil {
				if err == errTextLimit {
					err = r.rowTextError()
				}
				return rawCell{}, false, err
			}
		default:
			if err := x.skipElement(); err != nil {
				return rawCell{}, false, err
			}
		}
	}
	if !hasValue {
		row.text = row.text[:textStart]
		return rawCell{}, false, nil
	}

	start, end := uint32(textStart), uint32(len(row.text))
	raw = trimSpace(raw)
	switch ct {
	case cellFormulaString, cellInlineString:
		return rawCell{kind: ValueString, start: start, end: end}, true, nil
	case cellError:
		return rawCell{kind: ValueError, start: start, end: end}, true, nil
	case cellNumber:
		if len(raw) == 0 {
			return rawCell{}, false, nil
		}
		n, ok := parseNumber(raw)
		if !ok {
			return rawCell{}, false, r.badValue("number", raw)
		}
		if int(style) < len(r.styles) {
			if kind := r.styles[style]; kind != DateKindNone {
				return rawCell{kind: ValueDateTime, num: n, date: kind}, true, nil
			}
		}
		return rawCell{kind: ValueNumber, num: n}, true, nil
	case cellShared:
		i, ok := parseDigits(raw)
		if !ok || int(i) >= row.sst.len() {
			return rawCell{}, false, r.badValue("shared string index", raw)
		}
		return rawCell{kind: ValueString, start: i, shared: true}, true, nil
	case cellBool:
		switch string(raw) {
		case "1", "true":
			return rawCell{kind: ValueBool, num: 1}, true, nil
		case "0", "false":
			return rawCell{kind: ValueBool}, true, nil
		}
		return rawCell{}, false, r.badValue("boolean", raw)
	default:
		if serial, kind, ok := isoToSerial(string(raw), row.date1904); ok {
			return rawCell{kind: ValueDateTime, num: serial, date: kind}, true, nil
		}
		row.text = append(row.text, raw...)
		return rawCell{kind: ValueString, start: start, end: uint32(len(row.text))}, true, nil
	}
}

func (r *Rows) badValue(what string, raw []byte) error {
	shown := raw
	for i, n := 0, 0; i < len(raw); n++ {
		if n == 40 {
			shown = raw[:i]
			break
		}
		_, size := utf8.DecodeRune(raw[i:])
		i += size
	}
	return r.x.malformed("row index %d has an invalid %s %s", r.row.index-1, what, strconv.Quote(string(shown)))
}

// parseNumber parses a cell number. Integers of up to 15 digits, exact in a float64, take a
// fast path.
func parseNumber(raw []byte) (float64, bool) {
	digits := raw
	negative := len(raw) > 0 && raw[0] == '-'
	if negative {
		digits = raw[1:]
	}
	if len(digits) > 0 && len(digits) <= 15 {
		var n int64
		integer := true
		for _, c := range digits {
			if c < '0' || c > '9' {
				integer = false
				break
			}
			n = n*10 + int64(c-'0')
		}
		if integer {
			if negative {
				n = -n
			}
			return float64(n), true
		}
	}
	for _, c := range raw {
		// Excel writes decimal numbers only; strconv would also accept hex, underscores, NaN
		// and infinities.
		if !(c >= '0' && c <= '9' || c == '.' || c == '-' || c == '+' || c == 'e' || c == 'E') {
			return 0, false
		}
	}
	n, err := strconv.ParseFloat(string(raw), 64)
	return n, err == nil
}

// parseColumn parses the column letters of a cell reference such as AB12; 0 means invalid.
func parseColumn(reference []byte) uint32 {
	column := uint32(0)
	letters := 0
	for _, c := range reference {
		switch {
		case c >= 'A' && c <= 'Z':
			column = column*26 + uint32(c-'A'+1)
		case c >= 'a' && c <= 'z':
			column = column*26 + uint32(c-'a'+1)
		default:
			return column
		}
		if letters++; letters > 3 {
			return 0
		}
	}
	return column
}

// Row is one row of a worksheet, owned by the [Rows] that returned it and overwritten by its
// next call to Next.
type Row struct {
	index    int
	props    rowProps
	cells    []rawCell
	text     []byte
	str      string
	strValid bool
	sst      *stringTable
	date1904 bool
}

type rowProps struct {
	height       float64
	outlineLevel uint8
	hidden       bool
	collapsed    bool
	hasHeight    bool
}

// OutlineLevel returns the outline (grouping) level of the row, 0 to 7.
func (r *Row) OutlineLevel() int { return int(r.props.outlineLevel) }

// Hidden reports whether the row is hidden.
func (r *Row) Hidden() bool { return r.props.hidden }

// Collapsed reports whether the row is the summary row of a collapsed group.
func (r *Row) Collapsed() bool { return r.props.collapsed }

// Height returns the height of the row in points, and false if the row stores none.
func (r *Row) Height() (float64, bool) { return r.props.height, r.props.hasHeight }

// Index returns the 0-based row index: 0 for Excel's row 1, 1,048,575 for its last row.
func (r *Row) Index() int { return r.index - 1 }

// Len returns the number of cells with a value.
func (r *Row) Len() int { return len(r.cells) }

// Width returns the number of columns up to and including the last cell with a value, 0 for a
// row without values. It is the length of the slice that [Row.AppendValues] appends.
func (r *Row) Width() int {
	if len(r.cells) == 0 {
		return 0
	}
	return int(r.cells[len(r.cells)-1].column)
}

// Cell returns the 0-based column index (A = 0) and the value of the i-th cell with a value,
// 0 <= i < Len.
func (r *Row) Cell(i int) (column int, v Value) {
	c := &r.cells[i]
	return int(c.column) - 1, r.value(c)
}

// Cells returns an iterator over the 0-based column index (A = 0) and the value of each cell
// with a value, in column order, so that row.Get(column) returns the same value.
func (r *Row) Cells() iter.Seq2[int, Value] {
	return func(yield func(int, Value) bool) {
		for i := range r.cells {
			if !yield(int(r.cells[i].column)-1, r.value(&r.cells[i])) {
				return
			}
		}
	}
}

// Get returns the value at a 0-based column index (A = 0), or an empty Value if the cell has
// no value or the index is negative or beyond the last column.
func (r *Row) Get(column int) Value {
	if column < 0 || column >= MaxColumns {
		return Value{}
	}
	i, found := slices.BinarySearchFunc(r.cells, column+1, func(c rawCell, column int) int { return int(c.column) - column })
	if !found {
		return Value{}
	}
	return r.value(&r.cells[i])
}

// AppendValues appends [Row.Width] values to dst, entry i holding the value at column index i
// (A = 0) and empty Values filling the gaps, and returns the extended slice.
func (r *Row) AppendValues(dst []Value) []Value {
	column := uint32(1)
	for i := range r.cells {
		for ; column < r.cells[i].column; column++ {
			dst = append(dst, Value{})
		}
		dst = append(dst, r.value(&r.cells[i]))
		column++
	}
	return dst
}

func (r *Row) value(c *rawCell) Value {
	switch c.kind {
	case ValueString, ValueError:
		if c.shared {
			return Value{kind: ValueString, text: r.sst.get(c.start)}
		}
		if !r.strValid {
			// One string per row holds all of its inline text, so taking values allocates at
			// most once per row and the strings stay valid after the row is reused.
			r.str = string(r.text)
			r.strValid = true
		}
		return Value{kind: c.kind, text: r.str[c.start:c.end]}
	case ValueDateTime:
		return Value{kind: ValueDateTime, num: c.num, date: c.date, date1904: r.date1904}
	}
	return Value{kind: c.kind, num: c.num}
}
