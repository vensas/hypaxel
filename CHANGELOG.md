# Changelog

All notable changes to Hypaxel are recorded here. Versions apply to every package (Rust crates,
Python, Node.js, .NET, Java, Go and PHP).

## 0.6.0 (unreleased)

### Added

- **Rust: document properties** ([#13](https://github.com/vensas/hypaxel/issues/13),
  [#55](https://github.com/vensas/hypaxel/issues/55), [#56](https://github.com/vensas/hypaxel/issues/56)).
  `XlsxWriter::set_properties(&DocumentProperties)` writes the core properties (title, subject,
  author, keywords, description, category, status, last modified by, created, modified), the
  extended properties company, manager and application, and custom properties of type text,
  number, boolean and date (`CustomValue`) to `docProps/core.xml`, `app.xml` and `custom.xml`.
  Only the parts in use are written; without properties the output is unchanged, and no current
  time is stamped, so a fixed creation date gives byte-identical files. `XlsxReader::properties()`
  reads all three kinds from any producer; missing parts and empty elements read as `None`.
  `PropertyDate` is a UTC time to the second, with `chrono` conversions behind the `chrono`
  feature. Output validates against the Open XML SDK and is read back by LibreOffice and openpyxl.
- **.NET: document properties** ([#13](https://github.com/vensas/hypaxel/issues/13),
  [#59](https://github.com/vensas/hypaxel/issues/59), [#60](https://github.com/vensas/hypaxel/issues/60)).
  `XlsxWriter.SetProperties(DocumentProperties)` writes the core properties (`Title`, `Subject`,
  `Author`, `Keywords`, `Description`, `Category`, `Status`, `LastModifiedBy`, `Created`,
  `Modified`), the extended properties `Company`, `Manager` and `Application`, and custom
  properties (`CustomProperty` with a `string`, `double`, `bool` or `DateTimeOffset` value; see
  `SetCustom`, `GetCustom`, `RemoveCustom`) in the same bytes as the Rust core.
  `XlsxReader.GetProperties()` reads them from any producer, including Strict Open XML. Without
  properties the output is unchanged. The output passes the Open XML SDK validator.
- **Go: document properties** ([#13](https://github.com/vensas/hypaxel/issues/13),
  [#61](https://github.com/vensas/hypaxel/issues/61), [#62](https://github.com/vensas/hypaxel/issues/62)).
  `Writer.SetProperties(DocumentProperties)` writes the core, extended and custom properties
  (`CustomProperty` with a string, number, bool or `time.Time` value); an empty string or zero time
  means not set, and `SetCustom` and `CustomValue` match names ignoring case.
  `Reader.Properties()` reads them from any producer. Without properties the output is unchanged.
  excelize reads the written properties back.
- **Java: document properties** ([#13](https://github.com/vensas/hypaxel/issues/13),
  [#63](https://github.com/vensas/hypaxel/issues/63), [#64](https://github.com/vensas/hypaxel/issues/64)).
  `XlsxWriter.setProperties(DocumentProperties)` writes the core, extended and custom properties
  (text, number, boolean, `Instant`); `DocumentProperties` is immutable, with a builder.
  `XlsxReader.properties()` reads them from any producer, including Strict Open XML. Without
  properties the output is unchanged. Apache POI reads the written properties back.
- **Python: document properties** ([#13](https://github.com/vensas/hypaxel/issues/13),
  [#57](https://github.com/vensas/hypaxel/issues/57)). `Writer.set_properties(**properties)`
  takes `title`, `subject`, `author`, `keywords`, `description`, `category`, `status`,
  `last_modified_by`, `company`, `manager`, `application`, `created` and `modified` (datetime or
  date, converted to UTC) and `custom`, a dict of str, int, float, bool or datetime values.
  `Reader.properties` returns a dict with the same keys (`None` for what is not set, aware UTC
  datetimes), so `w.set_properties(**r.properties)` copies them. Without properties the output is
  unchanged. openpyxl reads the written properties back.
- **Python: rows that carry their properties** ([#23](https://github.com/vensas/hypaxel/issues/23),
  [#53](https://github.com/vensas/hypaxel/issues/53)). `iter_rows`, `read_rows` and `Reader.rows`
  take `with_properties=True` to yield `Row` objects with `values`, `row_number`,
  `outline_level`, `hidden`, `collapsed` and `height`, which stay with each row after it is
  collected; `len()`, indexing and iteration work on the values. Plain rows stay lists, with no
  change in speed (0.115 s against 0.118 s for 100k rows, best of 7, same machine).
- **Node.js and browsers: document properties** ([#13](https://github.com/vensas/hypaxel/issues/13),
  [#58](https://github.com/vensas/hypaxel/issues/58)). `Writer.setProperties(properties)` takes a
  `DocumentProperties` object (`title`, `subject`, `author`, `keywords`, `description`, `category`,
  `status`, `lastModifiedBy`, `company`, `manager`, `application`, `created` and `modified` as
  `Date`, and `custom`, an object of strings, numbers, booleans and `Date`s), and
  `Workbook.properties()` returns the same shape, on the native engine and on WebAssembly. Without
  properties the output is unchanged. ExcelJS reads the written properties back.
- **Node.js and browsers: rows that carry their properties**
  ([#23](https://github.com/vensas/hypaxel/issues/23), [#54](https://github.com/vensas/hypaxel/issues/54)).
  `readRows`, `iterRows` and `Workbook.rows` take `withProperties: true` to yield frozen `ReadRow`
  objects (`values`, `rowNumber`, `outlineLevel`, `hidden`, `collapsed`, `height`) that keep their
  properties after `toArray()`; `SheetRows` is generic over the row type. Plain rows stay arrays,
  with no measurable change in speed.
- **PHP: document properties** ([#13](https://github.com/vensas/hypaxel/issues/13),
  [#65](https://github.com/vensas/hypaxel/issues/65)). `Writer::setProperties(DocumentProperties)`
  writes the core properties (title, subject, author, keywords, description, category, status,
  last modified by, created, modified), the extended properties company, manager and application,
  and custom properties of type text, number, boolean and date, in the same bytes as the Rust
  core. `DocumentProperties` is immutable, with `withCustom()` and `customValue()`. Only the parts
  in use are written: a workbook without properties is unchanged, and the current time is never
  stamped. Invalid text, names, numbers and dates throw `InvalidArgumentException` when set.
- **Node.js and browsers: merged ranges on read** ([#85](https://github.com/vensas/hypaxel/issues/85)).
  `Workbook.mergedRanges(sheet)` (name or 0-based index, the first sheet by default) returns a
  sheet's merged ranges as frozen `MergedRange` objects (`firstRow`, `firstColumn`, `lastRow`,
  `lastColumn`, 1-based), the arguments `Worksheet.mergeCells` takes, from top to bottom, then
  left to right, on the native engine and on WebAssembly. The Rust core reads them in a pass that
  skips the cell data: 0.23 s for 1M rows (0.66 s on WebAssembly), against 1.29 s to read every
  row and 16.6 s for SheetJS's `!merges`. Reading rows does not change. A reversed range is
  normalised, a single-cell range is left out, and a reference that cannot be parsed or lies
  outside the sheet throws `XlsxError`. The new read option `maxMergedRanges` (default
  1,048,576) bounds the ranges of one sheet. The Node.js benchmarks gain `merged_bench.mjs`.
- **Python: merged ranges on read** ([#84](https://github.com/vensas/hypaxel/issues/84)).
  `Reader.merged_ranges(sheet)` (name or 0-based index, the first sheet by default) returns a
  sheet's merged ranges as `(first_row, first_col, last_row, last_col)` tuples (1-based), the
  arguments `Worksheet.merge_cells` takes, from top to bottom, then left to right, read by the
  Rust core in a pass that skips the cell data: 0.24 s for 1M rows, against 1.31 s to read every
  row and 4.13 s for python-calamine's `merged_cell_ranges`. Reading rows does not change. A
  reversed range is normalised, a single-cell range is left out, and a reference that cannot be
  parsed or lies outside the sheet raises `XlsxError`. The new option `max_merged_ranges` of
  `open_workbook` and `Reader` (default 1,048,576) bounds the ranges of one sheet. The Python
  benchmarks gain `merged_bench.py`.
- **.NET: merged ranges on read** ([#86](https://github.com/vensas/hypaxel/issues/86)).
  `XlsxReader.GetMergedRanges(name)` and `GetMergedRanges(index)` return a sheet's merged ranges
  as `MergedRange` values (`FirstRow`, `FirstColumn`, `LastRow`, `LastColumn`, 1-based), the
  arguments `Worksheet.MergeCells` takes, from top to bottom, then left to right. Each call reads
  the worksheet part once more and skips the cell data without parsing it: 0.28 s for 1M rows,
  against 0.75 s to read every row and 1.35 s for ExcelDataReader's `MergeCells`. Reading rows does
  not change. A reversed range is normalised, a single-cell range is left out, and a reference that
  cannot be parsed or lies outside the sheet throws `XlsxReadException` (`Malformed`). The new
  option `XlsxReaderOptions.MaxMergedRanges` (default 1,048,576) bounds the ranges of one sheet.
  The skip stays linear on crafted cell data, including long runs of comments, CDATA sections and
  processing instructions ([#95](https://github.com/vensas/hypaxel/issues/95)).
- **Go: merged ranges on read** ([#87](https://github.com/vensas/hypaxel/issues/87)).
  `Reader.MergedRanges(name)` and `MergedRangesAt(index)` return a sheet's merged ranges as
  `MergedRange` values (`FirstRow`, `FirstColumn`, `LastRow`, `LastColumn`, 1-based), the
  arguments `Sheet.MergeCells` takes, from top to bottom, then left to right. Each call reads the
  worksheet part once more and skips the cell data without parsing it: 1.15 s for 1M rows, as long
  as reading every row (Go's inflate is the floor, 1.10 s) at about 40% less CPU time, against
  69 s and 8 GB for excelize's `GetMergeCells`. Reading rows does not change. A reversed range is
  normalised, a single-cell range is left out, and a reference that cannot be parsed or lies
  outside the sheet returns `ErrMalformed`. The new option `WithMaxMergedRanges` (default
  1,048,576) bounds the ranges of one sheet.
- **Java: merged ranges on read** ([#88](https://github.com/vensas/hypaxel/issues/88)).
  `XlsxReader.mergedRanges(name)` and `mergedRanges(index)` return a sheet's merged ranges as
  `MergedRange` records (`firstRow`, `firstColumn`, `lastRow`, `lastColumn`, 1-based), the
  arguments `Worksheet.mergeCells` takes, from top to bottom, then left to right. Each call reads
  the worksheet part once more and skips the cell data without parsing it: 0.27 s for 1M rows, and
  0.97 s for every row plus the ranges, against 2.81 s for FastExcel's rows plus `getMergedCells`.
  Reading rows does not change. A reversed range is normalised, a single-cell range is left out,
  and a reference that cannot be parsed or lies outside the sheet throws `XlsxException`
  (`MALFORMED`). The new option `ReadOptions.maxMergedRanges` (default 1,048,576) bounds the
  ranges of one sheet. The Java benchmarks gain `merged.sh`.
- **Rust: merged ranges on read** ([#83](https://github.com/vensas/hypaxel/issues/83)).
  `XlsxReader::merged_ranges(name)` and `merged_ranges_at(index)` return a sheet's merged ranges as
  `MergedRange` values (`first_row()`, `first_column()`, `last_row()`, `last_column()`, 1-based),
  the arguments `Sheet::merge_cells` takes, from top to bottom, then left to right. Each call reads
  the worksheet part once more and skips the cell data without parsing it, in linear time also on
  crafted input: 0.21 s for 1M rows, against 0.72 s to read every row and 1.63 s for calamine's
  `merge_cells_by_sheet_name`. Reading rows does not change. A reversed range is normalised, a
  single-cell range is left out, and a reference that cannot be parsed or lies outside the sheet
  returns `Error::Malformed`. The new option `ReadOptions::max_merged_ranges` (default 1,048,576)
  bounds the ranges of one sheet. The reader benchmark gains `generate-merges`, `hypaxel-merges`
  and `calamine-merges`.
- **Column visibility on read (.NET, Rust, Python, Node.js, Go, Java)**
  ([#39](https://github.com/vensas/hypaxel/issues/39)). Excel does not show a column with a width
  of 0 even without the hidden flag. Readers now report such a column as not visible, and still
  return its width of 0 and the hidden flag as stored, so callers can tell a zero-width column from
  one hidden with its width kept. Columns the sheet does not list are visible.
  - Rust: `ColumnWidth::is_visible()`, `SheetLayout::is_column_visible(column)`.
  - Python: `ColumnWidth.visible`, `RowIterator.column_visible(col)`.
  - Node.js: `ColumnWidth.visible`, `SheetLayout.columnVisible(column)`.
  - .NET: `ColumnWidth.Visible`, `WorksheetReader.IsColumnVisible(column)`.
  - Go: `ColumnWidth.Visible()`, `SheetLayout.ColumnVisible(column)`.
  - Java: `ColumnWidth.visible()`, `SheetReader.columnVisible(column)`.
- Python: an import benchmark that reads a 93 MB workbook with eight sheets, all of them and only
  one, against python-calamine, fastexcel, pandas and openpyxl (read-only and default mode)
  (`python/benchmarks/multisheet_read_bench.py`). Results in `python-read-multisheet.json` and
  `python-read-multisheet-one.json`.
- `scripts/verify.sh` runs the local checks of every implementation a branch changes, with the
  CI workflows' path filters (`--plan` lists them without running). `.factory/config.json` runs it
  from `main` for the software factory.

### Changed

- **All implementations: every row and column position is 0-based** (breaking,
  [#114](https://github.com/vensas/hypaxel/issues/114)). Cell A1 is row 0, column 0 and
  XFD1048576 is row 1,048,575, column 16,383, in every API of every language, writers and readers
  alike. This covers reading values by column, row indexes, merged ranges, tables, column-width
  runs and lookups, column options, starting a row at a given index, the auto filter and the
  column-letter and cell-reference helpers. Counts stay counts (frozen rows and columns, skipped
  rows and cells, outline levels, `column_widths` lists whose entry `i` is column `i`), A1
  references keep Excel's notation, and written files are byte-identical to 0.5.0. Error messages
  name a cell (`B7`) or a row index. Add `- 1` where code passed Excel's row and column numbers.
  - Rust: `Row::get(index)` and `Cell::column()`; `Row::last_column()` is replaced by
    `Row::width()` and `Row::number()` by `Row::index()`; `Sheet::row()` and `column()` are
    replaced by `row_count()` and `column_count()`, the number of rows started and of cells in the
    current row, which is also the index the next row or cell gets; `column_name(0)` is `"A"`
    and `cell_ref(0, 0)` is `"A1"`.
  - Python: `Worksheet.row` is replaced by `row_count`, `Row.row_number` by `row_index` and
    `RowIterator.row_number` by `row_index` (`None` before the first row); `header_row` defaults
    to 0; empty header cells are named `column_0`, `column_1`, … after their column index.
  - Node.js and browsers: `Worksheet.row` is replaced by `rowCount`, `ReadRow.rowNumber` and
    `SheetRows.rowNumber` by `rowIndex` (`undefined` before the first row); `headerRow` defaults
    to 0; empty header cells are named `column_0`, … .
  - .NET: the `XlsxRow` indexer and value accessors and `XlsxCell.Column`;
    `XlsxRow.LastColumn` is replaced by `Width` and `Number` by `Index`;
    `Worksheet.RowNumber` and `ColumnNumber` are replaced by `RowCount` and `ColumnCount`;
    `BeginRow(rowIndex, …)`; `WorksheetOptions.Columns` keys and `SetColumn` are 0-based.
  - Go: `Row.Get(i)`, `Row.Cells()` and `Row.Cell(i)`; `Row.LastColumn()` is replaced by
    `Row.Width()`; `Row.Index()` is 0-based; `Sheet.Row()` and `Column()` are replaced by
    `RowCount()` and `ColumnCount()`; `RowOptions.Index` is replaced by
    `Sheet.BeginRowAt(index, opts)`; `ColumnName(0)` is `"A"` and `CellRef(0, 0)` is `"A1"`.
  - Java: `Row.getValue` and the other value accessors, `Row.column(i)` and `CellValue.column()`;
    `Row.lastColumn()` is replaced by `Row.width()` and `Row.number()` by `Row.index()`;
    `Worksheet.rowNumber()` and `columnNumber()` are replaced by `rowCount()` and
    `columnCount()`; `beginRowAt(rowIndex)`; `CellReference` and `SheetOptions` columns are
    0-based.
  - PHP: `Worksheet::row()` and `column()` are replaced by `rowCount()` and `columnCount()`;
    `beginRowAt`, `mergeCells`, `autoFilter`, `Table` and `SheetOptions` columns are 0-based.
- **PHP: requires PHP 8.3 or later** (breaking for PHP 8.2). `composer.json` requires `php >=8.3`
  and PHPStan checks against 8.3; CI tests 8.3, 8.4 and 8.5. The test dependencies (current
  OpenSpout releases) no longer install on PHP 8.2, so 8.2 could not be tested any more.
- **Rust, Python, Node.js, .NET, Go, Java: a missing table part no longer fails `tables()`**
  ([#49](https://github.com/vensas/hypaxel/issues/49),
  [#50](https://github.com/vensas/hypaxel/issues/50),
  [#51](https://github.com/vensas/hypaxel/issues/51),
  [#52](https://github.com/vensas/hypaxel/issues/52)). A table relationship that points to a
  part missing from the package is skipped, and the sheet's other tables are returned. A table
  part that exists but is damaged still fails with an error naming the part (Rust:
  `Error::Malformed`; Python and Node.js: `XlsxError`; .NET: `XlsxReader.GetTables` throws
  `XlsxReadException` with `Kind` `Malformed`; Go: `Reader.Tables` and `Reader.TablesAt` return
  `ErrMalformed` in a `*ReadError` whose `Part` names it; Java: `XlsxReader.tables` throws
  `XlsxException` of kind `MALFORMED` whose `part()` names it). The new test workbook
  `testdata/reader/excel-missing-table.xlsx` has one such relationship next to a valid table.
- **Python: `RowIterator.column_widths` returns `ColumnWidth` objects** (breaking). Each run has
  `first_column`, `last_column`, `width`, `hidden` and `visible` instead of being a
  `(first_col, last_col, width, hidden)` tuple; code that unpacks the tuples must read the
  attributes instead.
- **.NET, Go: one sheet lookup in the readers** ([#101](https://github.com/vensas/hypaxel/issues/101)).
  Internal cleanup, no change in behaviour. `XlsxReader.OpenWorksheet`, `GetTables` and
  `GetMergedRanges` (.NET) and `Reader.RowsAt`, `TablesAt` and `MergedRangesAt` (Go) share one index
  check and one worksheet-part check. New tests pin their errors: an index out of range, a sheet
  without a worksheet relationship and a missing worksheet part.
- **Benchmarks: each results file names the commit it measured, and stale figures are flagged.**
  The new required `commit` field holds the full hash of the measured code (set for every
  existing suite to the commit that published its figures). `scripts/check_benchmarks.py`
  requires it to be in HEAD's history and warns about every suite whose implementation's library
  code changed after it; CI fetches the full history for that.
  All published figures were re-measured for this release (see below).
- **Benchmarks: pinned competitor versions for Python and PHP.** `python/benchmarks/requirements.txt`
  and `php/benchmarks/composer.json` install the versions the published figures name (PHP's needs
  PHP 8.4); `php/benchmarks/bench.php` prints the OpenSpout and PhpSpreadsheet versions it ran
  with. The .NET 100k-row suites gain a `reproduce` command that covers all four runtimes.
- **Benchmarks: `benchmarks/remeasure.py`** re-runs every published suite of the chosen
  implementations on the current machine and writes logs, the environment (commit, hardware,
  load, runtime and library versions) and a summary that maps each suite to its figures, under
  `benchmarks/runs/`. It does not edit the results files.
- **Benchmarks: every published figure re-measured** on one commit, on the same Apple M1 Max, otherwise
  idle, against the newest releases of the compared libraries; the Node.js suites now all run on
  Node.js 26 and the Python ones on Python 3.13. The Node.js README now gives the browser build's
  real download size (264 KB of gzipped WebAssembly; it said 171 KB, but 0.5.0 was already 258 KB).
  The agent skills quote the new figures.
- **Benchmarks: weekly regression check.** The `Benchmark regression` workflow builds the latest
  release and the current commit of each implementation on one runner, runs Hypaxel's own write
  and read cases against both in alternating fresh processes (`scripts/bench_regression.py`), and
  fails when the median time grows by more than 15% or the median peak RSS by more than 20% and
  4 MB. These figures stay in the job summary and are never published.

### Fixed

- **Benchmarks on Linux: per-case peak RSS no longer includes the parent process.** The Go
  (`go/tests/cmd/bench`), Node.js (`bench.mjs`, `read_bench.mjs`, `merged_bench.mjs`) and Python
  (`read_bench.py`, `merged_bench.py`, `multisheet_read_bench.py`) benchmarks run each case in a
  child process that reported `ru_maxrss`, which on Linux also counts the memory of the parent the
  child was started from, so every case showed at least the parent's peak. They now read `VmHWM`
  from `/proc/self/status` on Linux; macOS, where the published figures come from, is unchanged.
- **.NET: merged ranges that start in the same cell keep the file's order**
  ([#106](https://github.com/vensas/hypaxel/issues/106)). `XlsxReader.GetMergedRanges` sorted
  with an unstable sort, so overlapping ranges that start in the same cell (only crafted files
  have them; Excel does not allow overlapping merges) could come back in another order. They now
  keep the order of the file, as in Rust, Go and Java. Other results do not change.

## 0.5.0 (2026-11-22)

### Added

- **Custom table styles (all implementations)** ([#20](https://github.com/vensas/hypaxel/issues/20)).
  The table style type can name a style defined in the workbook, not only one of Excel's built-in
  styles. Readers return a custom style by name instead of as "no style", so a table that was read
  can be written back with its style. The writer stores the name as given (1–255 UTF-16 code
  units, no control characters) without Excel's `_xHHHH_` escapes; Excel applies it only if the
  workbook defines the style. Names of built-in styles still read as the built-in style.
  - Rust: `TableStyle::Custom(String)`, `TableStyle::from_name` (names read from a file) and
    `TableStyle::parse` (names typed by a user, rejecting mistyped built-in names).
  - .NET: `TableStyle.Custom(name)`, `TableStyle.FromName(name)`, `TableStyle.IsCustom`.
  - Go: `TableStyleCustom(name)` and `TableStyle.Custom()`.
  - Java: `TableStyle.custom(name)`, `TableStyle.fromName(name)`, `TableStyle.isCustom()`.
  - PHP: `TableStyle::custom($name)`.
  - Python and Node.js: `add_table(style=...)` / `addTable({ style })` take a name that is not a
    built-in one as a custom style, and `tables()` returns the stored name. A name starting with
    `TableStyle` (in any case) must be a built-in style, so `TableStyleMedium29` or
    `TableStyleMeduim2` still raise an error instead of producing an unstyled table.
- **Configurable reader limits (.NET, Rust, Python, Node.js and browsers, Go, Java)**
  ([#25](https://github.com/vensas/hypaxel/issues/25)). The limits for the tables of a sheet, XML
  tokens and row text can be set where the shared string limit is set, with the previous fixed
  values as defaults: most tables per worksheet (4,096), bytes of table, column and style names
  per worksheet (64 MiB), largest XML token (16 MiB) and text per row (256 MiB). Every
  implementation rejects values below 1 with its invalid-argument error when the reader is
  created (Rust `Error::InvalidArgument`, .NET `ArgumentOutOfRangeException`, Go
  `ErrInvalidArgument`, Java `INVALID_ARGUMENT`, Python `ValueError`, Node.js `XlsxError`); token
  limits from 1 to 64 KiB count as 64 KiB. Exceeding a limit gives the existing limit error,
  naming the option. The 16,384
  columns per table and column ranges per sheet stay fixed: they are Excel's grid width.
  - Rust: `ReadOptions::max_tables`, `max_table_bytes`, `max_token_bytes`, `max_row_text_bytes`.
  - .NET: `XlsxReaderOptions.MaxTables`, `MaxTableBytes`, `MaxTokenBytes`, `MaxRowTextBytes`
    (row text counts two bytes per character, as .NET holds it).
  - Go: `WithMaxTables`, `WithMaxTableBytes`, `WithMaxTokenBytes`, `WithMaxRowTextBytes`.
  - Java: `ReadOptions.Builder.maxTables`, `maxTableBytes`, `maxTokenBytes`, `maxRowTextBytes`.
  - Python: `open_workbook(max_tables=, max_table_bytes=, max_token_bytes=, max_row_text_bytes=)`.
  - Node.js and browsers: `ReadOptions.maxTables`, `maxTableBytes`, `maxTokenBytes`,
    `maxRowTextBytes`.

### Changed

- **Hidden columns without a width are reported (.NET, Rust, Python, Node.js and browsers, Go,
  Java)** ([#21](https://github.com/vensas/hypaxel/issues/21)). The worksheet layout now lists a
  column that is hidden but stores no width, which was skipped and so reported as visible. Its
  width is absent, and the width lookup returns absent for it.
- **Breaking:** the column width entry's width is optional: Rust `ColumnWidth::width()` →
  `Option<f64>`, .NET `ColumnWidth.Width` → `double?`, Java `ColumnWidth.width()` →
  `OptionalDouble`, Go `ColumnWidth` gains `HasWidth`, Python `column_widths` tuples and Node.js
  `ColumnWidth.width` may hold `None` / `undefined`.
- **Breaking:** the table style types changed to carry a custom name. Rust `TableStyle` is no
  longer `Copy` and `name()` takes `&self`; Go `TableStyle` is a struct (still comparable with
  `==`) and `TableStyleNone` is a variable. Python and Node.js accept names other than
  `TableStyle…` as custom styles instead of rejecting them.

- Package metadata (all implementations) links the project website,
  [hypaxel.libs.vensas.de](https://hypaxel.libs.vensas.de), as the homepage.

## 0.4.0 (2026-11-22)

### Added

- **Streaming XLSX reader for Node.js and browsers.** The `hypaxel` npm package reads workbooks on
  the Rust core reader, natively in Node.js and on WebAssembly in browsers, with the same API.
  `openWorkbook` (path, `file:` URL, bytes, `Blob`/`File`, `Response`, web or Node.js stream) and
  `openWorkbookSync` return a `Workbook` with `sheets` (name, visibility, kind), `sheetNames`,
  `date1904`, `rows(sheet, { skipEmpty })` and `records(sheet, { headerRow })`; helpers
  `iterRows` / `readRows` and `iterRecords` / `readRecords`. Rows are arrays and iterate with
  `for...of` or `for await...of`; in Node.js the async form parses on the libuv thread pool so the
  event loop stays free. Values are `string`, `number`, `boolean`, `Date` (dates, date-times and
  times of day, in local time or UTC like the writer's `dates` option), elapsed milliseconds for
  `[h]:mm` durations, error strings and `null`. Rows cross into JavaScript in binary batches, and
  repeated shared strings are decoded once. Same row and record semantics as Python. Read
  benchmark against ExcelJS's streaming reader and SheetJS (`node/benchmarks/read_bench.mjs`).
- **Readers return tables, row properties and column widths (.NET, Rust, Python, Node.js and
  browsers, Go, Java)** ([#1](https://github.com/vensas/hypaxel/issues/1)). A file written with
  Hypaxel can now be checked with Hypaxel alone. Same semantics everywhere:
  - Tables are returned as the writer's own table type, so a table that was read can be compared
    with, or passed to, `add_table`: name, range, column names, style, header row, filter buttons,
    banded rows and columns, first and last column highlight. Table parts are read only on
    request; reading values does not touch them. They are returned from top to bottom, then left
    to right, whatever order the file lists them in (Excel lists them in reverse). A custom
    (non-built-in) style reads as "no style", and a table written without a header row reads
    back without filter buttons.
  - The table type gains a totals-row flag (Rust `Table::totals_row`, .NET
    `ExcelTable.HasTotalsRow`, Go `Table.TotalsRow`, Java `ExcelTable.totalsRow()`, Python
    `totals_row`, Node.js `totalsRow`), set by the reader when the last row of the range is a
    totals row. Totals rows cannot be written yet: `add_table` rejects a table that has the flag
    set, because Excel repairs a totals row whose columns do not declare their functions.
  - Each row has its outline level (0–7), hidden and collapsed flags and its height (absent when
    the row stores none).
  - Rows that the file stores without any value (a spacer row with a height, an empty hidden
    row) are still skipped by default. A new reader option returns them with their number and
    properties and no cells: Rust `ReadOptions::include_empty_rows`, .NET
    `XlsxReaderOptions.IncludeEmptyRows`, Go `WithEmptyRows`, Java
    `ReadOptions.Builder.includeEmptyRows`. Python (`include_empty_rows=`) and Node.js
    (`includeEmptyRows`) already return rows without values as empty lists; there the option
    adds their properties and returns such rows after the last value too, and `skip_empty` /
    `skipEmpty` still drops them.
  - Each worksheet has its column widths (runs of columns with their hidden flag, explicit and
    auto-fitted alike), lookups by column for the width and the hidden flag,
    `outline_summary_above` and the declared row outline levels. They precede the rows in the
    file and are available before the first row is read.
  - Rust: `XlsxReader::tables(name)` / `tables_at(index)` → `Vec<Table>`; `Row::outline_level`,
    `is_hidden`, `is_collapsed`, `height`; `Rows::layout()` → `SheetLayout` (`column_widths`,
    `column_width`, `is_column_hidden`, `outline_summary_above`, `row_outline_levels`) with
    `ColumnWidth`; `TableStyle::name()` is now public.
  - Python: `Reader.tables(sheet)` → dicts with `add_table`'s keys; on the row iterator
    `row_number`, `outline_level`, `hidden`, `collapsed`, `height`, `column_widths`,
    `column_width(col)`, `column_hidden(col)`, `outline_summary_above`, `row_outline_levels`.
  - Node.js and browsers: `Workbook.tables(sheet)` → `ReadTable` (`firstRow`, `firstColumn`,
    `lastRow`, `lastColumn`, `options`); on `SheetRows` `rowNumber`, `outlineLevel`, `hidden`,
    `collapsed`, `height`, `layout()` / `layoutAsync()` → `SheetLayout` (`columnWidths`,
    `columnWidth`, `columnHidden`, `outlineSummaryAbove`, `rowOutlineLevels`) with
    `ColumnWidth`. The layout and row properties travel in the row batches, identically on both
    engines.
  - .NET: `XlsxReader.GetTables(name or index)` → `IReadOnlyList<ExcelTable>`;
    `XlsxRow.OutlineLevel`, `Hidden`, `Collapsed`, `Height`; `WorksheetReader.ColumnWidths`,
    `GetColumnWidth`, `IsColumnHidden`, `OutlineSummaryAbove`, `RowOutlineLevels`;
    `ColumnWidth`.
  - Go: `Reader.Tables(name)` / `TablesAt(index)` → `[]Table`; `Row.OutlineLevel`, `Hidden`,
    `Collapsed`, `Height`; `Rows.Layout()` → `*SheetLayout` (`ColumnWidths`,
    `ColumnWidth(column)`, `ColumnHidden(column)`, `OutlineSummaryAbove`, `RowOutlineLevels`)
    with `ColumnWidth`.
  - Java: `XlsxReader.tables(name or index)` → `List<ExcelTable>` (which gains `equals`,
    `hashCode` and `toString`); `Row.outlineLevel`, `hidden`, `collapsed`, `height`;
    `SheetReader.columnWidths`, `columnWidth`, `columnHidden`, `outlineSummaryAbove`,
    `rowOutlineLevels`; `ColumnWidth`.
  - Checked against the same workbook saved by Excel for Mac and by LibreOffice Calc, and against
    tables with a totals row saved by Excel and downloaded from Google Sheets, and a sheet
    exported by Apple Numbers (`testdata/reader/`), in every implementation.
  - Go: `TableStyleMedium(2)` is now the zero `TableStyle`, so a table written with it compares
    equal to the table read back.
  - Limits for untrusted input: at most 4,096 tables per sheet, 16,384 columns per table, 64 MiB
    of table and column names per sheet, 16,384 column ranges per sheet and 65,536
    relationships per part (links to external targets do not count). A table part that a
    sheet references several times is read once.
  - Integer attributes (row numbers, outline levels, column ranges) are read as plain digits in
    every implementation; the Rust core no longer accepts a leading `+`.
  - When the rows of a worksheet end, the readers read the rest of its ZIP entry, so a damaged
    entry is reported even when the damage lies after the rows or the sheet has none (Rust, .NET,
    Java, and through the core Python and Node.js; Go already did). A failure while reading the
    layout is reported again by every later layout call and by the next row call, in every
    implementation; in Node.js this includes a sheet that cannot be opened, which used to end
    silently after the first error.
  - Table names are decoded like column names, so a name that looks like an Excel escape (such
    as `T_x0041_`, which Excel stores as `T_x005f_x0041_`) reads back as written.
  - .NET: `ExcelTable` compares `Columns` by their names, so a table read back equals the one
    that was written.
  - Asking for the layout of a worksheet reader that was closed before the layout was read is an
    error instead of an empty result (.NET `ObjectDisposedException`, Go `ErrRowsClosed`, Java
    `INVALID_STATE`, Node.js `XlsxError`).
- Benchmark results as JSON: every table in an implementation's Performance section is published
  in `<implementation>/benchmarks/results/<id>.json`, and the root README's "At a glance" figures
  in `benchmarks/highlights.json` (format in `benchmarks/README.md`). Memory metrics name what they
  measure (`allocated`, `peakRss`, `peakHeap`, `wasmMemory`). `scripts/check_benchmarks.py`, run in
  CI, checks the files against the README tables.
- Rust: peak memory for writing 1M rows, against rust_xlsxwriter, with a `write_bench` example
  that runs each case in its own process.
- README "At a glance": memory figures next to the write and read timings.
- `benchmarks/highlights.json`: each entry links to the results files behind it with `suite`, and
  with `comparisonSuite` and `memorySuite` when the comparison or memory figure comes from another
  table. The check fails on a link to a missing file or to another language's file.
- .NET: peak RSS for writing 100k and 1M rows, against SpreadCheetah and ClosedXML, with a
  `--write-rss` mode that runs each case in its own process and writes to a file.

### Changed

- Benchmarks: every published figure was re-measured, one implementation after another, on the
  same Apple M1 Max (macOS 26.6) on an otherwise idle machine. Rust and Python writing were
  previously measured on a Linux Xeon, and some figures came from runs on a busy machine. Python
  also gains 1M-row write and read tables. The comparison ratios in the READMEs follow the new
  figures; notably rust_xlsxwriter is ~8–9x slower than Hypaxel on this machine (was ~11–14x on
  the Xeon).
- .NET: the `--read-quick` read benchmark also prints the CPU time of the best run, summed over all
  threads.
- .NET README: the background decompression table lists time and CPU time in separate columns;
  the figures for several concurrent readers moved to the text.
- README "At a glance" and highlights: comparisons from another scale than the timing say so (.NET
  against ClosedXML and PHP against PhpSpreadsheet are from 100k rows), the browser comparison
  uses the 300k-row figures only (~14x faster than SheetJS), and paired read memory figures name both files ("peak 49 MB inline / 141 MB shared").
- `dotnet-read-background.json` names what it compares with, and the check requires every suite to
  list its compared versions.
- PHP: `vensas/hypaxel` is prepared for Packagist. A workflow publishes `php/` to a generated,
  read-only repository with `git subtree split`, fast-forwarding its `main` and creating release
  tags without ever moving a published one (`docs/publishing-php.md`). The Composer archive leaves
  out tests, benchmarks, examples and tool configuration.
- Releases: one `Release` workflow publishes a release tag to Packagist, to nuget.org, crates.io,
  npm and PyPI through Trusted Publishing, to Maven Central, and to the Go module proxy by creating the `go/vX.Y.Z` tag that Go needs for
  a module in a subdirectory. It first checks that every manifest declares the tag's version
  (`docs/releasing.md`). A manual dry run builds, tests and smoke-tests everything without
  publishing. The PHP split workflow now only keeps the split repository's `main` in step.
- Rust: `hypaxel` and `hypaxel-axum` can be published to crates.io (they were marked
  `publish = false`). The README lists the `cargo add` commands, and its links work on crates.io.
- Node.js: the npm package is released with the native addon for all five targets (Linux x64 and
  arm64 linked against glibc 2.17, macOS x64 and arm64, Windows x64) and the WebAssembly build.
  Each release installs the packed tarball on every target with Node.js 22 before publishing it.
  The README's links work on npmjs.com.
- Python: releases publish wheels for CPython 3.10–3.14 on Linux x86_64 and aarch64 (manylinux and
  musllinux), macOS x86_64 and arm64 and Windows x64, plus an sdist that builds from source. Each
  release installs the wheels with Python 3.10 and 3.14 on every platform before uploading them.
  The README's links work on PyPI.
- Java: a `release` Maven profile builds the sources and javadoc jars, signs every artifact and
  publishes `de.vensas:hypaxel` to Maven Central through the Central Portal. The README's
  coordinates name the current version.
- .NET: both NuGet packages carry the README, a symbol package (`.snupkg`) and a project URL, and CI
  builds are deterministic with Source Link. `Hypaxel.AspNetCore` gains its package README. The
  README lists the `dotnet add package` commands, and its links work on nuget.org.

## 0.3.0 (2026-11-20)

### Added

- **Streaming XLSX reader (.NET, Rust, Python, Go, Java).** Rows are read one at a time, with
  memory bounded by the shared string table plus one row. Every implementation has its own
  dependency-free parser and the same semantics.
  - Rust: `XlsxReader::open` / `new` / `with_options`, `sheets()` (name, visibility, kind),
    `worksheet(name)` / `worksheet_at(index)` → `Rows::next_row()` → `Row` (`number`, `cells`,
    `get`, `values`). `Value` covers strings, numbers, booleans, errors and `ExcelDateTime` for
    date, time and duration formats in both date systems, with chrono conversions.
    `with_source` shares the parsed workbook across handles; `ReadOptions` caps the shared string
    table.
  - Python: `open_workbook` / `Reader` (paths, bytes, binary file objects), `iter_rows` /
    `read_rows`, `iter_records` / `read_records` and `read_dataframe` (pandas or polars). Values
    are `str`, `int`, `float`, `bool`, `datetime`, `time`, `timedelta`, error strings and `None`.
  - .NET: `XlsxReader.Open` / `new XlsxReader(stream)`, `OpenWorksheet(name or index)` →
    `WorksheetReader.Read()` / `Row` with allocation-free `TryGet…` accessors and `ExcelValue`
    structs; `XlsxReadException` with `Kind` and `Part`.
  - Go: `OpenReader` / `NewReader(io.ReaderAt, size)`, `Rows(name)` / `RowsAt(index)` with
    `Next`/`Row`/`Err` or `Rows.All()` (`iter.Seq2`); `ReadError` with sentinel errors.
  - Java: `XlsxReader.open(Path | SeekableByteChannel | byte[] | InputStream)`,
    `worksheet(name or index)` → `SheetReader.nextRow()`, iterator or `stream()`; `XlsxException`
    gains kinds and the failing part.
  - Accepts Strict Open XML, prefixed namespaces, cells without references, rich and inline text
    and ISO 8601 dates. Rejects DTDs, oversized tokens and ZIP entries that do not match their
    declared size or CRC. Names legacy `.xls`, encrypted and non-spreadsheet files in the error.
- **Browser support for the Node.js package (WebAssembly).** The `hypaxel` npm package now runs in
  browsers and other runtimes without native modules on the Rust core compiled to WebAssembly
  (171 KB gzipped), with the same API as in Node.js. Bundlers pick the build through the `browser` export
  condition; `hypaxel/wasm` selects it explicitly. Adds `init()` / `initSync()` to load the
  module, `toBlob()` for downloads, and a pull-based `webStream()`. In Node.js `init()` is a no-op
  and nothing else changes. Both engines share one Rust crate (`node/engine`) and produce
  byte-identical files. Browser benchmarks against SheetJS and ExcelJS in headless Chrome.
- Read benchmarks against each ecosystem's readers: calamine (Rust); openpyxl, python-calamine,
  pandas and fastexcel (Python); Sylvan.Data.Excel, ExcelDataReader and MiniExcel (.NET);
  excelize, xlsxreader and tealeg/xlsx (Go); FastExcel and Apache POI (Java).

### Fixed

- Rust, .NET: with the 1904 date system, 9999-12-31 is written as a date instead of text.

## 0.2.0 (2026-11-19)

### Added

- **Excel tables:** `Sheet::add_table` (Rust), `Worksheet.add_table` (Python), `addTable` (Node.js,
  Java, PHP), `Worksheet.AddTable` (.NET) and `Sheet.AddTable` (Go) turn a range into a named,
  styled table with filter buttons and banded rows. Built-in Light/Medium/Dark styles, optional header row, workbook-unique names,
  validation of names, column names and overlaps with other tables, merged cells and the worksheet
  auto filter.
- **Row outline levels (grouping):** `RowOptions` with height, style, outline level 0–7, hidden and
  collapsed; the sheet declares its deepest level up front (`row_outline_levels` /
  `RowOutlineLevels`), and `outline_summary_above` places group buttons above each group.
- **Auto-fit column widths:** `SheetOptions::autofit_columns` / `autofit(AutoFit)` and the
  equivalents in every binding. The sheet's output is held back for a sample (default 1,000 rows,
  at most 8 MiB of XML), widths are estimated from text, number formats and font sizes, and
  streaming resumes. Memory stays bounded; explicit widths take precedence.

### Changed

- A row started explicitly with `begin_row*` / `BeginRow` is filled by the next whole-row write
  (`add_row`, `write_row`, records, objects) instead of a new row being started after it. Rows that
  already contain cells are unaffected.
- Python: `write_row` accepts `height`, `outline_level`, `hidden` and `collapsed`; `begin_row`
  accepts `outline_level`, `hidden` and `collapsed`.
- Node.js: the native `beginRow` takes an options object.
- .NET: `BeginRow` validates all arguments before ending the open row, and worksheet options are
  validated before the worksheet's part is opened. `sheet.BeginRow(null)` with a literal `null` no
  longer compiles because it is ambiguous with the new `BeginRow(RowOptions)` overload.

## 0.1.0 (2026-11-18)

- First version: forward-only, constant-memory XLSX writer in Rust and .NET, with Python and
  Node.js packages built on the Rust core, and native Java, Go and PHP implementations.
