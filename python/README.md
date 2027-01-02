# Hypaxel for Python

**High-performance, constant-memory XLSX (Excel) writer and streaming reader for Python, powered by Rust.**

Hypaxel writes `.xlsx` files as a forward-only stream. Rows are converted, serialized and compressed
in native code as you write them, so memory stays flat whether you export 10 rows or 10 million.
It can stream a download to the browser while your query is still running.

- **Fast:** writes 100k rows × 10 columns in 0.07 s, about **50x faster than XlsxWriter** and
  **about 90x faster than openpyxl**. DataFrames are **17–35x faster** than `pandas.to_excel` and
  `polars.write_excel`, with 9–31x less memory.
- **Streaming:** sync and async generators that plug into FastAPI/Starlette, Django and Flask
  streaming responses.
- **Data you already have:** tuples and lists, dicts, dataclasses, named tuples, pydantic models,
  pandas and polars DataFrames, sync and async iterables (e.g. async database cursors).
- **Real Excel types:** `date`, `datetime` (timezone-aware ones are written as local time), `time`,
  `timedelta`, `Decimal`, numpy scalars, `bool`, and huge ints. NaN, None, NaT and pd.NA become
  empty cells.
- **Styles and layout:** fonts, fills, borders, alignment, number formats, merged cells, frozen
  panes, auto filters, Excel tables, row grouping, auto-fit columns, formulas, hidden sheets, tab colors.
- **Valid output:** checked with the Office Open XML schema validator and read back with openpyxl.
- **Fast reading:** `iter_rows` reads 100k rows × 10 columns in 0.13 s, about **26x faster than
  openpyxl** and 3.4–3.8x faster than python-calamine, in bounded memory. `read_dataframe` builds a
  pandas DataFrame 4–4.5x faster than `pandas.read_excel(engine="calamine")`, and a polars one
  faster than fastexcel. See [Reading](#reading).

Hypaxel is built on the [`hypaxel` Rust crate](https://github.com/vensas/hypaxel/blob/main/rust/README.md). The [.NET version](https://github.com/vensas/hypaxel/blob/main/dotnet/README.md) uses the same design.

## Install

```bash
pip install hypaxel
pip install "hypaxel[pandas]"       # extras: pandas, polars, starlette
```

## Quick start

```python
import datetime as dt
import hypaxel
from hypaxel import Formula, Styled

with hypaxel.Writer("report.xlsx") as wb:
    header = wb.add_style(bold=True, font_color="#FFFFFF", fill="#305496", align="center")
    money = wb.add_style(num_format="#,##0.00")

    ws = wb.add_worksheet("Sales", freeze_rows=1, column_widths=[20, 12, 14])
    ws.write_row(["Product", "Date", "Revenue"], style=header)
    ws.write_rows([
        ("Widget", dt.date(2024, 5, 1), Styled(1234.5, money)),
        ("Gadget", dt.date(2024, 5, 2), Styled(99.99, money)),
    ])
    ws.write_row(["Total", None, Styled(Formula("SUM(C2:C3)"), money)])
```

One-liners:

```python
hypaxel.to_xlsx(df, "orders.xlsx")                       # pandas or polars DataFrame
data: bytes = hypaxel.to_xlsx(orders)                    # list of dicts / dataclasses / models
hypaxel.to_xlsx(df, "out.xlsx", column_formats={"amount": "#,##0.00"})
```

## Reading

```python
import hypaxel

for row in hypaxel.iter_rows("orders.xlsx", "Orders"):      # sheet name or 0-based index
    print(row)                                               # ['Widget', 3, 9.99, datetime(...)]

records = hypaxel.read_records("orders.xlsx")                # [{"Product": "Widget", ...}, ...]
df = hypaxel.read_dataframe("orders.xlsx")                   # pandas; library="polars" for polars

with hypaxel.open_workbook(upload_bytes) as wb:             # path, bytes or binary file object
    print(wb.sheet_names, wb.sheets, wb.date_1904)
    for row in wb.rows("Orders", skip_empty=True):
        ...
```

- **Positions are 0-based** in every Hypaxel API, reading and writing alike: cell A1 is row 0,
  column 0. That covers `row[i]`, row indexes, merged ranges, tables, column-width runs and
  lookups, `header_row`, `column_name` and the writer's `merge_cells`, `autofilter` and
  `add_table`. Counts such as `freeze_rows` or `skip_rows(n)` are counts, and A1 references such
  as `"A1:C5"` are unchanged.
- **Rows** are lists: `row[i]` is the column at index `i` (0 = A), and a row ends at its last
  non-empty cell. Missing rows come back as `[]`, so `enumerate(rows)` gives row indexes (pass
  `skip_empty=True` to drop them).
- **Values** are `str`, `int` (integral numbers, as openpyxl returns them), `float`, `bool`,
  `datetime.datetime` for dates, `datetime.time` for times of day, `datetime.timedelta` for
  `[h]:mm` durations, error strings such as `"#N/A"`, and `None`. Formulas yield their cached
  result. Dates are recognised from the cell's number format, in both date systems; times are
  rounded to the millisecond.
- **Tables:** `wb.tables("Orders")` returns the sheet's Excel tables, one dict per table with the
  keys that `add_table` takes (`first_row`, `first_col`, `last_row`, `last_col`, `name`, `columns`,
  `style`, `header_row`, `autofilter`, `row_stripes`, `column_stripes`, `first_column`,
  `last_column`, `totals_row`), from top to bottom, then left to right. Tables are stored apart
  from the rows and are read only when you ask. A custom (non-built-in) table style reads as
  its name, and `add_table` writes a name that is not a built-in one as a custom style (Excel
  applies it only if the workbook defines it). Names starting with `TableStyle` must be built-in,
  so a typo such as `"TableStyleMeduim2"` raises `ValueError`. `totals_row` tells whether the last row of the range is a totals row; such a table can
  be read but not written. A table relationship whose part is missing from the package is
  skipped and the sheet's other tables are returned; a table part that exists but is damaged
  raises `XlsxError` naming the part.
- **Merged ranges:** `wb.merged_ranges("Orders")` returns the sheet's merged ranges as
  `(first_row, first_col, last_row, last_col)` tuples (0-based, inclusive), the arguments `merge_cells`
  takes, from top to bottom, then left to right, so `ws.merge_cells(*r)` writes one back. The file
  stores them after the rows, so each call reads the sheet once more and skips the cell data
  without parsing it; reading rows does not look at them, and a damaged merge list does not stop
  rows from being read. A range stored reversed (`C5:A1`) is returned as `(0, 0, 4, 2)`, and a
  range of a single cell is left out. A reference that cannot be parsed or lies outside the sheet
  raises `XlsxError`. A chart sheet has none.
- **Rows and columns:** the iterator returned by `wb.rows()` describes the row it returned last:
  `row_index` (`None` before the first row), `outline_level`, `hidden`, `collapsed` and `height`
  (`None` when the row stores no height). Rows that the file stores without values (a spacer row with a height, an empty hidden
  row) come back as `[]` with default properties; open the workbook with
  `include_empty_rows=True` to get their properties as well (such rows after the last value are
  then returned too, and `skip_empty=True` still drops them). Before the first row it already has the sheet's `column_widths` (a list of
  `ColumnWidth` runs with `first_column`, `last_column`, `width`, `hidden` and `visible`, explicit
  and auto-fitted alike; `width` is `None` for a hidden column stored without one, `hidden` is the
  flag in the file, and `visible` is False for hidden and zero-width columns), `column_width(col)`,
  `column_hidden(col)` (the hidden flag), `column_visible(col)` (False when hidden or 0 wide),
  `outline_summary_above` and `row_outline_levels`.

  ```python
  with hypaxel.open_workbook("orders.xlsx") as wb:
      table = wb.tables("Orders")[0]                       # table["name"], table["columns"], ...
      merged = wb.merged_ranges("Orders")                  # [(0, 0, 0, 3), ...] is A1:D1
      rows = wb.rows("Orders")
      width = rows.column_width(2)                         # column C; None = default width
      for row in rows:
          level, hidden = rows.outline_level, rows.hidden
  ```
- **Rows with their properties:** pass `with_properties=True` to `iter_rows`, `read_rows` or
  `wb.rows()` to get each row as a `Row` that keeps its `row_index`, `outline_level`, `hidden`,
  `collapsed` and `height` next to its `values`, so the properties survive `list(...)`.
  `len(row)`, `row[i]` and iteration work on the values. Plain rows stay lists and read as fast
  as before.

  ```python
  rows = hypaxel.read_rows("orders.xlsx", "Orders", with_properties=True)
  hidden = [r.row_index for r in rows if r.hidden]
  ```
- **Document properties:** `wb.properties` returns a dict with `title`, `subject`, `author`,
  `keywords`, `description`, `category`, `status`, `last_modified_by`, `company`, `manager`,
  `application`, `created` and `modified` (aware UTC `datetime`), `None` for what the file does not
  set, and `custom`, a dict of the custom properties in file order (text, `float`, `bool` or
  `datetime`; other types are left out). See [Document properties](#document-properties) for
  writing them.
- **Records:** `iter_records` / `read_records` use a header row (`header_row=0`, a row index).
  Empty header cells become `column_<i>` after their column index (`column_0` for A), repeated names get the first free suffix of `_2`, `_3`, ... and rows without values are
  skipped.
- **DataFrames:** `read_dataframe(source, sheet=0, *, header=True, library="pandas")`. Without a header
  the columns are named `column_0`, `column_1`, ... polars needs one type per column, so a column mixing text and dates arrives as text.
- **Memory:** rows are streamed. A path is read straight from disk; bytes and file objects are held
  in memory once. Beyond that, memory is bounded by the workbook's shared string table and one
  row. For untrusted uploads, `open_workbook` caps what a workbook can make the reader hold:
  `max_shared_strings_bytes=` (default 1 GiB) for the shared string table, `max_tables=` (4,096)
  and `max_table_bytes=` (64 MiB of names) for the tables of one sheet, `max_merged_ranges=`
  (1,048,576) for the merged ranges of one sheet, `max_token_bytes=`
  (16 MiB, at least 64 KiB) for one XML token and `max_row_text_bytes=` (256 MiB) for one row.
  Exceeding one raises `XlsxError` naming the option.
- **Errors:** `FileNotFoundError` for missing files and `XlsxError` for everything else. Messages
  name the problem, e.g. a legacy `.xls` or encrypted workbook, a sheet that does not exist (with
  the sheets that do), or a damaged part.

## Document properties

```python
import datetime as dt

w = hypaxel.Writer("orders.xlsx")
w.set_properties(
    title="Orders 2024",
    author="Reporting service",
    company="Example GmbH",
    created=dt.datetime(2024, 5, 1, 12, 0, tzinfo=dt.timezone.utc),
    custom={"Classification": "Internal", "Revision": 3, "Approved": True},
)
...
w.finish()

props = hypaxel.open_workbook("orders.xlsx").properties  # same keys; w.set_properties(**props) writes them back
```

`set_properties` takes the keys `Reader.properties` returns. Only what is set is written: without
properties the file has no properties parts and is byte-for-byte what it was before, and the
writer never stamps the current time, so a fixed `created` date gives identical files. Naive
datetimes are taken as UTC and `date` values as midnight UTC; seconds are kept, fractions
dropped. Custom values are `str`, `int` or `float` (stored as a number and read back as `float`),
`bool` and `datetime`/`date`; names are unique ignoring case. A later call replaces the earlier
one. Control characters XML cannot hold, empty or over-long (more than 255 characters) custom
names and numbers that are not finite raise `XlsxError`; wrong types raise `TypeError`.

## Records and DataFrames

```python
@dataclass
class Order:
    id: int
    customer: str
    amount: float
    placed: dt.date

wb = hypaxel.Writer("orders.xlsx")
hypaxel.write_records(wb, "Orders", orders, column_formats={"amount": "#,##0.00", "placed": "yyyy-mm-dd"})
hypaxel.write_dataframe(wb, "Summary", summary_df, index=True)
wb.finish()
```

The first record defines the columns. `write_records` accepts dicts, dataclasses, named tuples,
pydantic models, objects with `__dict__` or `__slots__`, and tuples. Every table gets a bold,
frozen header row, an auto filter, and column widths estimated from the headers.

DataFrames are converted column-wise in chunks, so memory stays bounded even for very large
frames.

## Streaming web responses

**FastAPI / Starlette**

```python
from hypaxel.starlette import XlsxResponse

@app.get("/orders.xlsx")
def orders():                                  # sync generator: runs in Starlette's thread pool
    return XlsxResponse(hypaxel.stream_records(load_orders()), filename="orders.xlsx")

@app.get("/live.xlsx")
async def live():                              # async source, e.g. an async DB cursor
    rows = await conn.stream("SELECT id, customer, amount FROM orders")
    return XlsxResponse(hypaxel.astream_rows(rows, header=["Id", "Customer", "Amount"]), filename="live.xlsx")
```

**Django**

```python
from django.http import StreamingHttpResponse

def export(request):
    response = StreamingHttpResponse(
        hypaxel.stream_records(Order.objects.values("id", "customer", "amount").iterator()),
        content_type=hypaxel.CONTENT_TYPE,
    )
    response["Content-Disposition"] = 'attachment; filename="orders.xlsx"'
    return response
```

**Flask:** `Response(hypaxel.stream_rows(rows, header=[...]), mimetype=hypaxel.CONTENT_TYPE)`

| Generator | Source |
| --- | --- |
| `stream_rows(rows, header=...)` | iterable of rows |
| `stream_records(records)` | iterable of dicts, dataclasses, models, ... |
| `stream_dataframe(df)` | pandas or polars DataFrame |
| `astream_rows(rows, header=...)` | async or sync iterable of rows |
| `astream_records(records)` | async or sync iterable of records |

**Custom layouts:** for full control (several sheets, styles, merges), use an in-memory writer and
`drain()`:

```python
def export():
    wb = hypaxel.Writer()                      # dest=None → in memory
    ws = wb.add_worksheet("Data")
    for batch in batches():
        ws.write_rows(batch)
        if chunk := wb.drain():                # roughly every 64 KiB of compressed output
            yield chunk
    yield wb.finish()
```

## API overview

| | |
| --- | --- |
| `Writer(dest=None, *, compression_level=1, shared_strings=False, flush_threshold=65536, date_1904=False)` | `dest`: path, binary file object, or `None` (in memory) |
| `Writer.add_style(bold=, italic=, underline=, strikethrough=, font_name=, font_size=, font_color=, fill=, border=, border_color=, border_bottom=, align=, valign=, wrap=, indent=, rotation=, num_format=)` | returns a `Style`. Identical styles are shared |
| `Writer.add_worksheet(name, *, freeze_rows=, freeze_columns=, column_widths=, hidden=, show_grid_lines=, tab_color=, autofit=, autofit_sample_rows=, autofit_max_width=, row_outline_levels=, outline_summary_above=)` | returns a `Worksheet`. The previous sheet is completed |
| `Writer.drain()` / `Writer.finish()` | in-memory chunks / complete the workbook |
| `Worksheet.write_row(values, style=None, *, height=, outline_level=, hidden=, collapsed=)`, `write_rows(rows)`, `write_columns(columns)`, `write_dicts(records, keys)` | bulk writers, with the loops running in Rust |
| `Worksheet.write(value)`, `skip_cells(n)`, `end_row()`, `begin_row(height=, style=, *, outline_level=, hidden=, collapsed=)`, `skip_rows(n)`, `row_count` | cell-by-cell control. A begun row is filled by the next write; `row_count` is the number of rows started, which is the index the next row gets |
| `Worksheet.merge_cells(r1, c1, r2, c2)`, `autofilter(r1, c1, r2, c2)` | ranges (0-based, inclusive: `merge_cells(0, 0, 0, 3)` is A1:D1) |
| `Worksheet.add_table(r1, c1, r2, c2, *, columns=, name=, style="TableStyleMedium2", header_row=, autofilter=, row_stripes=, column_stripes=, first_column=, last_column=)` | Excel table; `columns` must equal the header texts |
| `Formula("SUM(A1:A9)")`, `Styled(value, style)` | special cell values |
| `open_workbook(source, *, max_shared_strings_bytes=1 GiB, include_empty_rows=False, max_tables=4096, max_table_bytes=64 MiB, max_merged_ranges=1048576, max_token_bytes=16 MiB, max_row_text_bytes=256 MiB)` → `Reader` | `source`: path, bytes or binary file object; a context manager |
| `Reader.sheet_names`, `Reader.sheets`, `Reader.date_1904`, `Reader.rows(sheet=0, *, skip_empty=False)`, `Reader.close()` | `rows` iterates lists; several iterators can be open at once |
| `Reader.tables(sheet=0)` | the sheet's Excel tables as dicts with `add_table`'s keys |
| `Reader.merged_ranges(sheet=0)` | the sheet's merged ranges as `(r1, c1, r2, c2)` tuples, `merge_cells`'s arguments |
| `RowIterator.row_index`, `outline_level`, `hidden`, `collapsed`, `height` | properties of the row returned last |
| `RowIterator.column_widths`, `column_width(col)`, `column_hidden(col)`, `column_visible(col)`, `outline_summary_above`, `row_outline_levels` | sheet layout, available before the first row |
| `iter_rows` / `read_rows`, `iter_records` / `read_records`, `read_dataframe` | one-call readers; see [Reading](#reading) |

### Tables, row grouping and auto-fit

```python
ws = wb.add_worksheet("Regions", autofit=True, row_outline_levels=1, outline_summary_above=True)
ws.write_row(["Region", "Revenue"])
ws.write_row(["North", 300])
ws.write_row(["Store A", 120], outline_level=1)
ws.write_row(["Store B", 180], outline_level=1, hidden=True)
ws.add_table(0, 0, ws.row_count - 1, 1, columns=["Region", "Revenue"], name="Regions", style="TableStyleMedium9")
```

- `autofit=True` holds back the sheet's output until `autofit_sample_rows` rows (default 1,000,
  at most 8 MiB of XML) have been measured, then writes the widths and streams as usual. Explicit
  `column_widths` win; formulas and merged cells are not measured.
- `row_outline_levels` declares the deepest grouping level up front, because Excel reads it before
  the rows.
- Table names are unique in the workbook; tables cannot overlap each other, merged cells or an
  `autofilter` range.

## Performance

The same 10-column dataset as the .NET and Rust benchmarks (int, 2× str, 2× float, datetime,
bool, int, unique str, float). Python 3.13, macOS 26.6.2, Apple M1 Max, XlsxWriter 3.3.8, openpyxl
3.1.5, pandas 3.1.2, polars 2.2.0. Peak Python memory is measured with `tracemalloc` in a separate,
untimed run; the workbook is written to memory, so the figures include the output. Run it yourself
with `python benchmarks/bench.py 100000`.

| 100,000 rows | seconds | rows/s | peak Python memory |
| --- | ---: | ---: | ---: |
| **hypaxel** `write_rows` | **0.07** | **~1,360,000** | 5 MB (the output itself) |
| **hypaxel** `stream_rows` | **0.07** | **~1,380,000** | 11 MB |
| xlsxwriter (constant_memory) | 3.65 | 27,400 | 7 MB |
| openpyxl (write_only) | 6.32 | 15,800 | 7 MB |
| **hypaxel** pandas DataFrame* | **0.19** | 517,000 | 16 MB |
| pandas.to_excel (xlsxwriter)* | 6.67 | 15,000 | 147 MB |
| **hypaxel** polars DataFrame* | **0.19** | 513,000 | 8 MB |
| polars.write_excel* | 4.42 | 22,600 | 164 MB |

\* includes building the DataFrame from the row list.

| 1,000,000 rows | seconds | rows/s | peak Python memory |
| --- | ---: | ---: | ---: |
| **hypaxel** `write_rows` | **0.73** | **~1,380,000** | 53 MB (the output itself) |
| **hypaxel** `stream_rows` | **0.72** | **~1,380,000** | 106 MB |
| xlsxwriter (constant_memory) | 36.34 | 27,500 | 60 MB |
| openpyxl (write_only) | 63.32 | 15,800 | 66 MB |
| **hypaxel** pandas DataFrame* | **2.02** | 495,000 | 163 MB |
| pandas.to_excel (xlsxwriter)* | 68.50 | 14,600 | 1,446 MB |
| **hypaxel** polars DataFrame* | **2.74** | 364,000 | 53 MB |
| polars.write_excel* | 45.83 | 21,800 | 1,623 MB |

Measured on its own, the 1M-row polars case takes 1.80 s: 0.75 s to build the DataFrame and 1.05 s to
export it. The table shows the slower time it reaches near the end of the full suite.

Hypaxel's own memory stays flat: what grows is the output buffer (53 MB at 1M rows), which a
streaming response sends instead of keeping.

### Reading

The same 10 columns plus a header row, saved with a shared string table as Excel does. Every reader
runs in its own process; peak RSS covers the whole process (Python, modules and native memory);
imports are not timed. All readers return the same non-empty cells. Python 3.13, macOS 26.6.2,
Apple M1 Max, openpyxl 3.1.5, python-calamine 0.12.0, fastexcel 0.22.0, pandas 3.1.2, polars 2.2.0.
Run it yourself with `python benchmarks/read_bench.py 100000`.

| 100,000 rows (5.5 MB) | seconds | peak RSS |
| --- | ---: | ---: |
| **hypaxel** `iter_rows` | **0.13** | **27 MB** |
| python-calamine `iter_rows` | 0.49 | 108 MB |
| openpyxl (read_only) | 3.34 | 63 MB |
| **hypaxel** `read_dataframe` (pandas) | **0.17** | 174 MB |
| pandas.read_excel (calamine) | 0.69 | 309 MB |
| pandas.read_excel (openpyxl) | 4.00 | 193 MB |
| **hypaxel** `read_dataframe` (polars) | **0.18** | 134 MB |
| fastexcel `to_polars` | 0.25 | 185 MB |

| 1,000,000 rows (55 MB) | seconds | peak RSS |
| --- | ---: | ---: |
| **hypaxel** `iter_rows` | **1.28** | **68 MB** |
| python-calamine `iter_rows` | 4.37 | 863 MB |
| openpyxl (read_only) | not run | not run |
| **hypaxel** `read_dataframe` (pandas) | **1.76** | 912 MB |
| pandas.read_excel (calamine) | 7.83 | 2,262 MB |
| pandas.read_excel (openpyxl) | not run | not run |
| **hypaxel** `read_dataframe` (polars) | **1.89** | 787 MB |
| fastexcel `to_polars` | 2.72 | 924 MB |

openpyxl is skipped at 1M rows because it is too slow at that size.

### Importing a large workbook with many sheets

A data import that reads a 93 MB workbook with eight sheets of different shapes (5,000 to
300,000 rows, 8 to 40 columns, 16.8 million cells in all) and a shared string table: integers,
part codes and statuses that repeat, descriptive text, floats, dates and booleans. Each reader
runs once in its own process; peak RSS covers the whole process; imports are not timed. All
readers return the same non-empty cells. Same machine and versions as above. Run it yourself with
`python benchmarks/multisheet_read_bench.py 1.0` (scale `0.6` gives a 56 MB file).

| All 8 sheets (93 MB) | seconds | peak RSS |
| --- | ---: | ---: |
| **hypaxel** `open_workbook` + `rows` | **1.97** | **69 MB** |
| **hypaxel** `iter_records` | **3.25** | 275 MB |
| **hypaxel** `read_dataframe` (pandas) | **3.31** | 577 MB |
| fastexcel `to_polars` | 4.35 | 755 MB |
| python-calamine | 7.09 | 629 MB |
| pandas.read_excel (calamine) | 12.57 | 1,843 MB |
| openpyxl (read_only) | 51.95 | 208 MB |
| pandas.read_excel (openpyxl) | 64.27 | 723 MB |
| openpyxl `load_workbook` (default) | 77.14 | 6,452 MB |

| Last sheet only (80,000 rows × 12 columns) | seconds | peak RSS |
| --- | ---: | ---: |
| **hypaxel** `iter_rows` | **0.16** | **56 MB** |
| fastexcel `to_polars` | 0.42 | 209 MB |
| python-calamine | 0.59 | 148 MB |
| pandas.read_excel (calamine) | 0.85 | 660 MB |
| openpyxl (read_only) | 22.06 | 208 MB |
| openpyxl `load_workbook` (default) | 69.22 | 6,451 MB |

Hypaxel keeps one shared string table for the whole workbook and streams each sheet, so its
memory hardly depends on the number of sheets, and it reads a single sheet without touching the
others. openpyxl's default mode builds every cell of every sheet as an object, which takes over
6 GB here even when only one sheet is needed.

### Reading merged ranges

1,000,000 rows of the same 10 columns with inline strings, with the first two cells of every tenth
row merged: 100,000 merged ranges stored after the cell data, a 53.7 MB file. Each case runs in its
own process, best of three; peak RSS covers the whole process; imports are not timed. Both
merged-range readers return the same 100,000 ranges, which the printed checksum shows. Python
3.13, python-calamine 0.12.0, on the M1 Max (10 cores). Run it yourself with
`python benchmarks/merged_bench.py 1000000`.

| Case | seconds | peak RSS |
| --- | ---: | ---: |
| **hypaxel** `merged_ranges` | **0.24** | 40 MB |
| hypaxel `iter_rows`, every row | 1.31 | 22 MB |
| python-calamine `merged_cell_ranges` | 4.13 | 849 MB |

`merged_ranges` decompresses the worksheet and searches it for the end of the cell data instead of
parsing each cell. python-calamine has no call that reads only the merged ranges:
`get_sheet_by_index` loads every cell of the sheet into memory first.

## Notes and limits

- **Write order:** rows are written top to bottom, and one worksheet at a time. Column widths
  and frozen panes are set in `add_worksheet`.
- **Formulas:** they are stored without cached results; Excel recalculates them when the file
  opens.
- **Long text:** text over 32,767 characters raises `XlsxError`. The offending cell is left
  empty and the file stays valid.
- **GIL:** the GIL is held while writing (values are read from Python objects), so use threads
  for parallel exports of separate files.
- **Reading:** cached formula results are read, not formula text. Styles (other than date
  detection), comments and hyperlinks are not read.

## Development

```bash
cd python
uv venv && uv pip install maturin pytest pytest-asyncio pandas polars numpy openpyxl xlsxwriter fastapi httpx pydantic
.venv/bin/maturin develop --release
.venv/bin/python -m pytest
uv pip install -r benchmarks/requirements.txt   # benchmarks: competitors at the versions of the published figures
```
