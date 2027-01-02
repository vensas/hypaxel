# Test data

Workbooks saved by other applications, read by the reader tests of every implementation. The tests find
them relative to the repository root, so they need a checkout of the whole repository and do not
run from a published package.

The files contain generated data only and no author information. Keep it that way when adding one.

| File | Origin |
| --- | --- |
| `reader/excel.xlsx` | Written by Hypaxel (two tables, grouped, hidden and collapsed rows, row heights, column widths, a hidden column), then opened and saved by Microsoft Excel for Mac. The author fields and add-in references were removed from the package afterwards. |
| `reader/excel-missing-table.xlsx` | `reader/excel.xlsx` with the part `xl/tables/table2.xml` and its content type removed from the package. The sheet `Orders` still lists the relationship `rId2` and its `<tablePart>`, so one table relationship points to a missing part next to the valid table `Orders`. |
| `reader/libreoffice.xlsx` | The same Hypaxel workbook, converted to XLSX by LibreOffice Calc 25.2 (headless). LibreOffice drops the table styles and stores a height on every row. |
| `reader/excel-zero-width.xlsx` | Two cells, with column B given a width of 0 and no hidden flag, then opened and saved by Microsoft Excel for Mac. Excel shows the column as hidden and saves it with `hidden="1"` and the width of 0. The author fields, the saved folder path and add-in references were removed from the package afterwards. |
| `reader/excel-totals.xlsx` | A table of 1,000 rows with a totals row (label, average, sum and count), saved by Microsoft Excel for Mac. The cell values, column names and sheet name were then replaced with generated data, leaving the structure as Excel wrote it; Excel opens the result without repair. |
| `reader/google-sheets.xlsx` | The generated inventory table imported into Google Sheets and downloaded as XLSX, unchanged: a table with a custom style, no filter buttons and a totals row whose functions are stored as custom formulas; numbers written as `250.0`, a height on every row but the first. |
| `reader/excel-merges.xlsx` | Written by Hypaxel: sheet `Sales` with a title merged across `A1:G1`, quarter labels merged across `B2:D2` and `E2:G2` above the table `Sales` (`A3:G9`), and sheet `Layout` with a vertical merge `A1:A4`, a block `D1:F3` and `B6:C6`, each sheet listing its merges out of order. Then opened and saved by Microsoft Excel for Mac 16.115, which keeps the file's order. The last-modified-by field and the saved folder path were removed from the package afterwards. |
| `reader/libreoffice-merges.xlsx` | The same Hypaxel workbook, converted to XLSX by LibreOffice Calc 26.8 (headless), unchanged. LibreOffice lists the merges top to bottom, then left to right. |
| `reader/numbers.xlsx` | Apple Numbers' "Table and Chart" template exported as XLSX, unchanged: the table is written as plain cells (no Excel table), a chart sits in an empty first row 311.6 points high, the title is a merged range, and many cells carry a style but no value. |
| `reader/libreoffice-properties.xlsx` | Written by Hypaxel with generated core, extended and custom document properties (text, numbers, a boolean and a date), then converted to XLSX by LibreOffice Calc 24.2 (headless), unchanged. LibreOffice sorts the custom properties by name, writes the boolean as `1`, splits the keywords at the semicolon and writes empty elements for fields that are not set. |
