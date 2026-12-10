---
name: hypaxel-java
description: "Use Hypaxel for Java (de.vensas:hypaxel): High-performance, constant-memory XLSX writers and streaming readers. Load when installing Hypaxel, writing code against its API, wiring it into a web framework, or debugging errors and performance. Version 0.5.0. Generated from the official documentation."
license: "Apache-2.0"
compatibility: "Java: Java 17+"
metadata:
  library: "Hypaxel"
  version: "0.5.0"
  publisher: "vensas GmbH"
  documentation: "https://hypaxel.libs.vensas.de/docs/java"
  generator: "vensas-libs-web geo addon"
---

# Hypaxel for Java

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

```xml
<dependency>
  <groupId>de.vensas</groupId>
  <artifactId>hypaxel</artifactId>
  <version>0.5.0</version>
</dependency>
```

Packages: `de.vensas:hypaxel`. Requires Java 17+.

## Minimal examples

### Records to a worksheet

```java
import de.vensas.hypaxel.*;

public record Order(
        @ExcelColumn(name = "Order #", order = 0, width = 10) int id,
        String customer,
        @ExcelColumn(format = "#,##0.00") BigDecimal amount,
        @ExcelColumn(format = "yyyy-mm-dd") LocalDate created) {
}

try (XlsxWriter writer = XlsxWriter.create(Path.of("orders.xlsx"))) {
    writer.writeWorksheet("Orders", Order.class, orders);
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

- Java: Any OutputStream: Servlet, Spring StreamingResponseBody

## Common mistakes and troubleshooting

- [ExcelJS cannot read the file](https://hypaxel.libs.vensas.de/docs/troubleshooting#exceljs-cannot-read-the-file): Excel, LibreOffice, openpyxl, calamine and others open the file, but reading it with ExcelJS fails.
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
- [Java: client receives a complete-looking file with missing rows](https://hypaxel.libs.vensas.de/docs/troubleshooting#java-client-receives-a-complete-looking-file-with-missing-rows): An export fails half-way, but the client still receives a valid workbook that is missing rows.
- [Java: Spring stream fails outside a transaction](https://hypaxel.libs.vensas.de/docs/troubleshooting#java-spring-stream-fails-outside-a-transaction): Reading a repository `Stream` inside a `StreamingResponseBody` fails.
- [Java: mapped type is not accessible](https://hypaxel.libs.vensas.de/docs/troubleshooting#java-mapped-type-is-not-accessible): Object mapping fails for your record or class when running on the module path.
- [Writers and styles across threads](https://hypaxel.libs.vensas.de/docs/troubleshooting#writers-and-styles-across-threads): Errors or corrupted output when one writer is used from several threads, or a style from one writer is used with another.
- [Reader rejects the file](https://hypaxel.libs.vensas.de/docs/troubleshooting#reader-rejects-the-file): Opening a workbook for reading fails right away, or reading a sheet fails part-way through.
- [Untrusted uploads and the shared string table](https://hypaxel.libs.vensas.de/docs/troubleshooting#untrusted-uploads-and-the-shared-string-table): Reading an uploaded file uses much more memory than one row, or fails with a limit error.
- [Reader does not return formulas, styles or merged cells](https://hypaxel.libs.vensas.de/docs/troubleshooting#reader-does-not-return-formulas-styles-or-merged-cells): A formula cell reads as a number or text, a never-calculated formula reads as empty, and formatting is missing.
- [Java: rows change after reading the next one](https://hypaxel.libs.vensas.de/docs/troubleshooting#java-rows-change-after-reading-the-next-one): Rows collected from `nextRow()` or a `for (Row row : sheet)` loop all show the values of the last row.
- [Java: reading an InputStream uses a lot of memory](https://hypaxel.libs.vensas.de/docs/troubleshooting#java-reading-an-inputstream-uses-a-lot-of-memory)

## Performance

- [Performance](https://hypaxel.libs.vensas.de/docs/performance.md): How Hypaxel's write, read and browser benchmarks were measured, why writing and reading are fast, what compression trades, and how to reproduce them.
- [Benchmark results](https://hypaxel.libs.vensas.de/benchmarks.md) with hardware, versions and commands. Each implementation has its own benchmark, run separately. Compare each Hypaxel result with the other libraries in the same table, not across languages. Memory figures also measure different things per language (allocations, peak process memory or the language heap), so compare them within a language only.

## Compatibility

| Language | Packages | Requires | Engine | Status |
| --- | --- | --- | --- | --- |
| Java | de.vensas:hypaxel | Java 17+ | Native Java, java.base only; writer and streaming reader | published |

## Limitations

- PHP writes XLSX files but does not read them yet.
- Readers return cell values, tables and row and column properties, but not formula text, styles (other than dates), merged ranges, comments or hyperlinks.
- Tables with a totals row can be read but not written.
- Shared strings keep every distinct string in memory, and auto-fit holds back up to its sample (at most 8 MiB of XML) before the first bytes are sent.

## Guide contents

Sections of the [Hypaxel for Java](https://hypaxel.libs.vensas.de/docs/java.md):

- [Install](https://hypaxel.libs.vensas.de/docs/java#install)
- [Quick start](https://hypaxel.libs.vensas.de/docs/java#quick-start)
- [Reading](https://hypaxel.libs.vensas.de/docs/java#reading): `XlsxReader` reads workbooks the same way they are written: one row at a time, with memory bounded by the shared string table plus the current row.
- [Streaming HTTP responses](https://hypaxel.libs.vensas.de/docs/java#streaming-http-responses): The core artifact has no web dependencies; a response body is just an `OutputStream`. `XlsxWriter.CONTENT_TYPE` is the XLSX media type. Output reaches the client in chunks while rows are written, and closing the writer…
- [Object mapping](https://hypaxel.libs.vensas.de/docs/java#object-mapping): Columns are the record components of a record, or the properties of a class: its fields, in declaration order (superclasses first), that have a public accessor named `getX`, `isX` or `x`, followed by getters without a…
- [Full control with XlsxWriter](https://hypaxel.libs.vensas.de/docs/java#full-control-with-xlsxwriter)
- [Tables, row grouping and auto-fit](https://hypaxel.libs.vensas.de/docs/java#tables-row-grouping-and-auto-fit)
- [Options](https://hypaxel.libs.vensas.de/docs/java#options): `XlsxOptions.builder()`:
- [Dates and time zones](https://hypaxel.libs.vensas.de/docs/java#dates-and-time-zones): Excel has no time zones; a cell holds a wall-clock date and time.
- [Notes and limits](https://hypaxel.libs.vensas.de/docs/java#notes-and-limits): **ExcelJS as a reader:** by default Hypaxel omits cell references that follow from a cell's position. That is valid and is read by Excel, LibreOffice, Apache POI and openpyxl, but ExcelJS fails on such files. Set…
- [Performance](https://hypaxel.libs.vensas.de/docs/java#performance)
- [Building from source](https://hypaxel.libs.vensas.de/docs/java#building-from-source): The source is at [github.com/vensas/hypaxel](https://github.com/vensas/hypaxel), in the `java/` directory. Report bugs at [github.com/vensas/hypaxel/issues](https://github.com/vensas/hypaxel/issues).

## Authoritative documentation

- [Hypaxel for Java](https://hypaxel.libs.vensas.de/docs/java.md): Large Excel files in Java without the heap growth: stream XLSX from records to any OutputStream or Spring response, and read workbooks row by row.
- [Hypaxel documentation](https://hypaxel.libs.vensas.de/docs/index.md): Hypaxel writes XLSX files as a constant-memory stream in .NET, Rust, Python, Node.js, browsers, Go, Java and PHP, and reads them in all but PHP. Start here.
- [Getting started](https://hypaxel.libs.vensas.de/docs/getting-started.md): Install Hypaxel, write a first XLSX workbook, stream an Excel download from a web endpoint or the browser, and read a workbook back row by row.
- [API reference](https://hypaxel.libs.vensas.de/docs/api.md): Hypaxel API overview: writers, streaming readers, styles, worksheets, records, tables and web helpers mapped across seven languages, plus the browser build.
- [All documentation for LLMs](https://hypaxel.libs.vensas.de/llms.txt) and [in one file](https://hypaxel.libs.vensas.de/llms-full.txt)
- [Source code](https://github.com/vensas/hypaxel)
- [Issues](https://github.com/vensas/hypaxel/issues)
