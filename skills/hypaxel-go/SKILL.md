---
name: hypaxel-go
description: "Use Hypaxel for Go (github.com/vensas/hypaxel/go): High-performance, constant-memory XLSX writers and streaming readers. Load when installing Hypaxel, writing code against its API, wiring it into a web framework, or debugging errors and performance. Version 0.5.0. Generated from the official documentation."
license: "Apache-2.0"
compatibility: "Go: Go 1.26+"
metadata:
  library: "Hypaxel"
  version: "0.5.0"
  publisher: "vensas GmbH"
  documentation: "https://hypaxel.libs.vensas.de/docs/go"
  generator: "vensas-libs-web geo addon"
---

# Hypaxel for Go

Streaming Excel (XLSX) writers for .NET, Rust, Python, Node.js, browsers (WebAssembly), Go, Java and PHP, and streaming readers for .NET, Rust, Python, Node.js, browsers (WebAssembly), Go and Java. Memory stays flat whether you export 10 rows or 10 million.

This skill is generated from the published documentation at https://hypaxel.libs.vensas.de/docs for version 0.5.0. Where it and the documentation differ, the documentation is right. Do not use APIs that neither mentions.

## When to use

- Export large tables from a web service or batch job to XLSX with flat memory, from 10 rows to 10 million.
- Stream an Excel download to the HTTP client while the database query is still running.
- Build XLSX files in the browser with the WebAssembly build.
- Read large XLSX files or uploads row by row in .NET, Rust, Python, Node.js, browsers, Go or Java.

## Capabilities

- Constant-memory writing: Each cell is serialized to UTF-8 XML as it is written and deflated into a small buffer. Memory stays flat whether you export 10 rows or 10 million.
- Streaming readers: The .NET, Rust, Python, Node.js (and browsers), Go and Java readers return rows one at a time, with memory bounded by the shared string table plus one row. .NET, Rust, Go and Java each have their own dependency-free parser; Python, Node.js and browsers use the Rust one.
- Streams while you query: The destination never has to be seekable, so the first bytes reach the HTTP client while your database query is still running.
- Measured against the incumbents: Every implementation ships benchmarks against the established writers and readers in its ecosystem, with the hardware, versions and commands to reproduce them.
- Seven languages and the browser: .NET, Rust, Go, Java and PHP are native engines with no runtime dependencies. Python and Node.js run on the Rust core, which also runs in browsers as WebAssembly.
- Web framework integration: Download helpers for ASP.NET Core, axum, FastAPI, Django, Flask, Express, Fastify, Next.js, Hono, net/http, Spring, Symfony and Laravel.
- Valid, real Excel files: Output is checked against the Office Open XML schema validator and read back by independent readers such as Open XML SDK, calamine, openpyxl and LibreOffice.
- Spreadsheet features you need: Styles, dates, formulas, multiple sheets, frozen panes, merged cells, auto filters, Excel tables, row grouping and auto-fit columns.

## When not to use

- When a requirement hits one of the limitations below.

## Install

```bash
go get github.com/vensas/hypaxel/go
```

Packages: `github.com/vensas/hypaxel/go`. Requires Go 1.26+.

## Minimal examples

### Struct tags to a worksheet

```go
type Order struct {
	ID       int       `xlsx:"Order #,width=10"`
	Customer string    `xlsx:"Customer,width=30"`
	Created  time.Time `xlsx:"Created,date"`
	Amount   float64   `xlsx:"Amount,width=14,format=#,##0.00"`
}

func export(dst io.Writer, orders []Order) error {
	w := hypaxel.NewWriter(dst)
	if err := hypaxel.WriteSheet(w, "Orders", orders); err != nil {
		return err
	}
	return w.Close()
}
```

## Recommended patterns

- Write rows top to bottom and cells left to right; a writer cannot go back to an earlier row.
- One worksheet is open at a time: adding the next worksheet completes the previous one, so write each sheet completely first.
- Set column widths, frozen panes and the row outline depth in the worksheet options when the sheet is created; they cannot be changed after rows are written.
- Formulas are stored without cached results; Excel recalculates them when the file opens.
- Use one writer per export and register styles on that writer; a writer is not safe for concurrent use.
- For uploads from untrusted sources, lower the reader's shared string cap (default 1 GiB).

## Framework integrations

- Go: hypaxelhttp.Handler, hypaxelhttp.Serve

## Common mistakes and troubleshooting

- [ExcelJS cannot read the file](https://hypaxel.libs.vensas.de/docs/troubleshooting#exceljs-cannot-read-the-file): Excel, LibreOffice, openpyxl, calamine and others open the file, but reading it with ExcelJS fails.
- [Go: xlsxreader or tealeg/xlsx misreads the file](https://hypaxel.libs.vensas.de/docs/troubleshooting#go-xlsxreader-or-tealegxlsx-misreads-the-file): A file written by Hypaxel for Go opens in Excel, but `thedatashed/xlsxreader` or `tealeg/xlsx` reads cells in the wrong place or fails.
- [Excel limits exceeded](https://hypaxel.libs.vensas.de/docs/troubleshooting#excel-limits-exceeded): A write fails with an error about text length, columns or rows.
- [Formulas show no value until opened in Excel](https://hypaxel.libs.vensas.de/docs/troubleshooting#formulas-show-no-value-until-opened-in-excel): A formula cell has no computed value when the file is processed by a tool that does not calculate formulas.
- [Dates are shifted or show the wrong time zone](https://hypaxel.libs.vensas.de/docs/troubleshooting#dates-are-shifted-or-show-the-wrong-time-zone): Times in the sheet differ from what you expected by a few hours.
- [Old dates appear as text](https://hypaxel.libs.vensas.de/docs/troubleshooting#old-dates-appear-as-text): Dates before 1900 (or before 1904 with the 1904 date system, or after 9999 in Java and PHP) appear as text instead of dates.
- [9999-12-31 is text with the 1904 date system](https://hypaxel.libs.vensas.de/docs/troubleshooting#9999-12-31-is-text-with-the-1904-date-system): With the 1904 date system, the date 9999-12-31 appears as text instead of a date (Rust and .NET, before 0.3.0).
- [Unexpected date or number formats](https://hypaxel.libs.vensas.de/docs/troubleshooting#unexpected-date-or-number-formats): Dates show in a different format on another computer.
- [Large integers lose precision](https://hypaxel.libs.vensas.de/docs/troubleshooting#large-integers-lose-precision): Long IDs or `bigint` values end in different digits after opening the file.
- [Write order errors](https://hypaxel.libs.vensas.de/docs/troubleshooting#write-order-errors): Writing a row fails with a row-order error (for example `ErrRowOrder` in Go), or a cell ends up somewhere else than intended.
- [Cannot write to an earlier worksheet](https://hypaxel.libs.vensas.de/docs/troubleshooting#cannot-write-to-an-earlier-worksheet): Writing to a worksheet fails after another worksheet was added (for example `ErrSheetClosed` in Go).
- [Column widths or frozen panes cannot be set later](https://hypaxel.libs.vensas.de/docs/troubleshooting#column-widths-or-frozen-panes-cannot-be-set-later): There is no way to change column widths, frozen panes or the outline depth after rows have been written.
- [Row outline level rejected](https://hypaxel.libs.vensas.de/docs/troubleshooting#row-outline-level-rejected): Grouping a row fails (PHP throws an `InvalidArgumentException`), or the outline does not show as expected.
- [Excel repairs the file after adding a table](https://hypaxel.libs.vensas.de/docs/troubleshooting#excel-repairs-the-file-after-adding-a-table): Excel reports a problem with the table or repairs the file, or adding the table throws.
- [Auto-fit delays the first bytes](https://hypaxel.libs.vensas.de/docs/troubleshooting#auto-fit-delays-the-first-bytes): With auto-fit enabled, a download does not start immediately.
- [Memory grows with shared strings](https://hypaxel.libs.vensas.de/docs/troubleshooting#memory-grows-with-shared-strings): Memory use grows with the number of rows although Hypaxel is supposed to be constant-memory.
- [Node.js and PHP in-memory writers grow](https://hypaxel.libs.vensas.de/docs/troubleshooting#nodejs-and-php-in-memory-writers-grow): Memory grows while writing a large workbook with `new Writer()` (Node.js) or `Writer::inMemory()` (PHP), or with `Xlsx::toString()`.
- [Go: export failed after part of the file was sent](https://hypaxel.libs.vensas.de/docs/troubleshooting#go-export-failed-after-part-of-the-file-was-sent): `hypaxelhttp.Serve` returns an error, and writing an error response does not work.
- [Go: excelize shows no fill or border colors](https://hypaxel.libs.vensas.de/docs/troubleshooting#go-excelize-shows-no-fill-or-border-colors): Reading styles back with excelize returns empty fill and border colors.
- [Writers and styles across threads](https://hypaxel.libs.vensas.de/docs/troubleshooting#writers-and-styles-across-threads): Errors or corrupted output when one writer is used from several threads, or a style from one writer is used with another.
- [Reader rejects the file](https://hypaxel.libs.vensas.de/docs/troubleshooting#reader-rejects-the-file): Opening a workbook for reading fails right away, or reading a sheet fails part-way through.
- [Untrusted uploads and the shared string table](https://hypaxel.libs.vensas.de/docs/troubleshooting#untrusted-uploads-and-the-shared-string-table): Reading an uploaded file uses much more memory than one row, or fails with a limit error.
- [Reader does not return formulas, styles or merged cells](https://hypaxel.libs.vensas.de/docs/troubleshooting#reader-does-not-return-formulas-styles-or-merged-cells): A formula cell reads as a number or text, a never-calculated formula reads as empty, and formatting is missing.

## Performance

- [Performance](https://hypaxel.libs.vensas.de/docs/performance.md): How Hypaxel's write, read and browser benchmarks were measured, why writing and reading are fast, what compression trades, and how to reproduce them.
- [Benchmark results](https://hypaxel.libs.vensas.de/benchmarks.md) with hardware, versions and commands. Each implementation has its own benchmark, run separately. Compare each Hypaxel result with the other libraries in the same table, not across languages. Memory figures also measure different things per language (allocations, peak process memory or the language heap), so compare them within a language only.

## Compatibility

| Language | Packages | Requires | Engine | Status |
| --- | --- | --- | --- | --- |
| Go | github.com/vensas/hypaxel/go | Go 1.26+ | Native Go, standard library only; writer and streaming reader | published |

## Limitations

- PHP writes XLSX files but does not read them yet.
- Readers return cell values, tables and row and column properties, but not formula text, styles (other than dates), merged ranges, comments or hyperlinks.
- Tables with a totals row can be read but not written.
- Shared strings keep every distinct string in memory, and auto-fit holds back up to its sample (at most 8 MiB of XML) before the first bytes are sent.

## Guide contents

Sections of the [Hypaxel for Go](https://hypaxel.libs.vensas.de/docs/go.md):

- [Install](https://hypaxel.libs.vensas.de/docs/go#install)
- [Quick start](https://hypaxel.libs.vensas.de/docs/go#quick-start)
- [Streaming HTTP responses](https://hypaxel.libs.vensas.de/docs/go#streaming-http-responses)
- [Struct mapping](https://hypaxel.libs.vensas.de/docs/go#struct-mapping)
- [Full control with Writer](https://hypaxel.libs.vensas.de/docs/go#full-control-with-writer)
- [Tables, row grouping and auto-fit](https://hypaxel.libs.vensas.de/docs/go#tables-row-grouping-and-auto-fit)
- [Reading](https://hypaxel.libs.vensas.de/docs/go#reading): `OpenReader` opens a workbook by path, `NewReader` takes any `io.ReaderAt` and its size. Rows are streamed one at a time:
- [Options](https://hypaxel.libs.vensas.de/docs/go#options): Writer options are passed to `NewWriter(dst, opts...)`:
- [Write errors](https://hypaxel.libs.vensas.de/docs/go#write-errors): Functions that validate their arguments (`AddSheet`, `BeginRow`, `MergeCells`, `AutoFilter`, `AddTable`) return the error and leave the workbook usable. The cell methods return nothing, so that hot loops stay cheap: a…
- [Notes and limits](https://hypaxel.libs.vensas.de/docs/go#notes-and-limits): **Write order:** rows are written top to bottom, and one worksheet at a time. Column widths (unless auto-fitted), frozen panes and the outline depth are set when the worksheet is added. **Excel limits apply:**…
- [Performance](https://hypaxel.libs.vensas.de/docs/go#performance): On an Apple M1 Max, Hypaxel writes 100,000 rows × 10 columns in about 0.09 s and 1 million rows in about 0.85 s with typed cells, about 4.6 times faster than excelize's `StreamWriter` and 19 times faster than its in-memory API (100,000 rows).
- [Building from source](https://hypaxel.libs.vensas.de/docs/go#building-from-source): The source is at [github.com/vensas/hypaxel](https://github.com/vensas/hypaxel), in the `go/` directory. Report bugs at [github.com/vensas/hypaxel/issues](https://github.com/vensas/hypaxel/issues).

## Authoritative documentation

- [Hypaxel for Go](https://hypaxel.libs.vensas.de/docs/go.md): A Go Excel writer and reader with no dependencies: stream XLSX files to any io.Writer or http.ResponseWriter, and read large workbooks one row at a time.
- [Hypaxel documentation](https://hypaxel.libs.vensas.de/docs/index.md): Hypaxel writes XLSX files as a constant-memory stream in .NET, Rust, Python, Node.js, browsers, Go, Java and PHP, and reads them in all but PHP. Start here.
- [Getting started](https://hypaxel.libs.vensas.de/docs/getting-started.md): Install Hypaxel, write a first XLSX workbook, stream an Excel download from a web endpoint or the browser, and read a workbook back row by row.
- [API reference](https://hypaxel.libs.vensas.de/docs/api.md): Hypaxel API overview: writers, streaming readers, styles, worksheets, records, tables and web helpers mapped across seven languages, plus the browser build.
- [All documentation for LLMs](https://hypaxel.libs.vensas.de/llms.txt) and [in one file](https://hypaxel.libs.vensas.de/llms-full.txt)
- [Source code](https://github.com/vensas/hypaxel)
- [Issues](https://github.com/vensas/hypaxel/issues)
