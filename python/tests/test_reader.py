import datetime as dt
import io
import os
import sys

import openpyxl
import pandas as pd
import polars as pl
import pytest

import hypaxel
from hypaxel import Formula, Writer, XlsxError


def build(fill, **options) -> bytes:
    wb = Writer(**options)
    fill(wb)
    return wb.finish()


def test_reads_back_every_value_type():
    when = dt.datetime(2024, 3, 15, 13, 45, 30, 250_000)

    def fill(wb):
        ws = wb.add_worksheet("Data")
        ws.write_row(["text", 42, -7, 3.25, True, False, None, "after-gap"])
        ws.write_row([when, when.date(), dt.time(6, 30), dt.timedelta(hours=36, minutes=15)])
        ws.write_row([float("nan"), Formula("SUM(B1:C1)"), "", "<&>\"' 東京 😀\nline", 2**53, 0.1])

    for shared in (False, True):
        rows = hypaxel.read_rows(build(fill, shared_strings=shared))
        assert rows[0] == ["text", 42, -7, 3.25, True, False, None, "after-gap"]
        assert type(rows[0][1]) is int and type(rows[0][3]) is float
        assert rows[1] == [when, dt.datetime(2024, 3, 15), dt.time(6, 30), dt.timedelta(hours=36, minutes=15)]
        # NaN is written as an error cell; a formula without a cached value reads as None.
        assert rows[2] == ["#NUM!", None, "", "<&>\"' 東京 😀\nline", float(2**53), 0.1]


def test_sources_sheets_and_gaps(tmp_path):
    def fill(wb):
        wb.add_worksheet("First").write_row(["a"])
        ws = wb.add_worksheet("Second", hidden=True)
        ws.write_row(["header"])
        ws.skip_rows(2)
        ws.write_row([None, None, "C4"])

    data = build(fill)
    path = tmp_path / "book.xlsx"
    path.write_bytes(data)

    for source in (data, str(path), path, io.BytesIO(data)):
        with hypaxel.open_workbook(source) as wb:
            assert wb.sheet_names == ["First", "Second"]
            assert wb.sheets[1] == {"name": "Second", "visible": "hidden", "kind": "worksheet"}
            assert not wb.date_1904
            assert list(wb.rows()) == [["a"]]
            assert list(wb.rows("second")) == [["header"], [], [], [None, None, "C4"]]
            assert list(wb.rows(-1, skip_empty=True)) == [["header"], [None, None, "C4"]]

    # Two iterators over the same reader are independent.
    with hypaxel.open_workbook(path) as wb:
        a, b = wb.rows("First"), wb.rows("Second")
        assert next(b) == ["header"]
        assert next(a) == ["a"]


def test_matches_openpyxl_on_files_it_wrote(tmp_path):
    book = openpyxl.Workbook()
    ws = book.active
    ws.title = "Report"
    ws.append(["Name", "Amount", "When", "Flag", "Share"])
    ws.append(["Widget", 12.5, dt.datetime(2024, 5, 1, 8, 30), True, 0.25])
    ws.append(["Gadget", 7, dt.date(1999, 12, 31), False, None])
    ws["F5"] = "far away"
    ws["B6"] = "=1+1"
    ws["C2"].number_format = "yyyy-mm-dd hh:mm"
    path = tmp_path / "openpyxl.xlsx"
    book.save(path)

    ours = hypaxel.read_rows(path)
    theirs = [list(r) for r in openpyxl.load_workbook(path, read_only=True).active.iter_rows(values_only=True)]
    # openpyxl pads every row to the sheet width; we end rows at their last value.
    trimmed = []
    for row in theirs:
        while row and row[-1] is None:
            row.pop()
        trimmed.append(row)
    # openpyxl stores formulas without cached values; it reads back the formula text.
    assert trimmed[5] == [None, "=1+1"]
    assert len(ours) == 5
    assert ours == trimmed[:5]


def test_records_and_dataframes():
    def fill(wb):
        ws = wb.add_worksheet("S")
        ws.write_row(["id", "name", None, "name", "when"])
        ws.write_row([1, "Alice", "x", "dup", dt.date(2024, 1, 2)])
        ws.skip_rows(1)
        ws.write_row([2, "Bob"])
        ws.write_row([3, None, None, None, None, "extra"])

    data = build(fill)
    records = hypaxel.read_records(data)
    assert records == [
        {"id": 1, "name": "Alice", "column_2": "x", "name_2": "dup", "when": dt.datetime(2024, 1, 2)},
        {"id": 2, "name": "Bob", "column_2": None, "name_2": None, "when": None},
        {"id": 3, "name": None, "column_2": None, "name_2": None, "when": None, "column_5": "extra"},
    ]

    df = hypaxel.read_dataframe(data)
    assert list(df.columns) == ["id", "name", "column_2", "name_2", "when", "column_5"]
    assert df["id"].tolist() == [1, 2, 3]
    assert pd.api.types.is_datetime64_any_dtype(df["when"])

    frame = hypaxel.read_dataframe(data, library="polars", header=False)
    assert isinstance(frame, pl.DataFrame)
    assert frame.columns[:2] == ["column_0", "column_1"]
    assert frame.height == 4
    # A column mixing text and dates cannot be typed; polars gets it as text.
    assert frame["column_4"].to_list() == ["when", "2024-01-02 00:00:00", None, None]
    assert frame["column_0"].to_list() == ["id", "1", "2", "3"]

    with pytest.raises(ValueError):
        hypaxel.read_dataframe(data, library="duckdb")


def test_generated_header_names_never_collide():
    def fill(wb):
        ws = wb.add_worksheet("Data")
        ws.write_row(["name", "name_2", "name", "column_4", None, "name_3", "name"])
        ws.write_row([1, 2, 3, 4, 5, 6, 7])

    assert hypaxel.read_records(build(fill)) == [
        {"name": 1, "name_2": 2, "name_3": 3, "column_4": 4, "column_4_2": 5, "name_3_2": 6, "name_4": 7}
    ]


def test_reads_the_opened_file_after_its_path_is_replaced_or_deleted(tmp_path):
    def fill(wb):
        ws = wb.add_worksheet("Data")
        for i in range(1000):
            ws.write_row([i, f"row {i}"])

    path = tmp_path / "book.xlsx"
    path.write_bytes(build(fill, shared_strings=True))
    with hypaxel.open_workbook(path) as book:
        expected = list(book.rows())
        replacement = tmp_path / "other.xlsx"
        replacement.write_bytes(b"not a workbook")
        replacement.replace(path)
        assert list(book.rows()) == expected
        path.unlink()
        assert list(book.rows()) == expected


@pytest.mark.skipif(sys.platform == "win32", reason="counts descriptors in /dev/fd")
def test_close_releases_the_file(tmp_path):
    path = tmp_path / "book.xlsx"
    path.write_bytes(build(lambda wb: wb.add_worksheet("Data").write_row([1])))
    before = len(os.listdir("/dev/fd"))
    book = hypaxel.open_workbook(path)
    assert len(os.listdir("/dev/fd")) == before + 1
    book.close()
    assert len(os.listdir("/dev/fd")) == before
    with pytest.raises(ValueError, match="closed"):
        book.rows()


def test_round_trips_a_dataframe():
    df = pd.DataFrame({"n": [1, 2, 3], "x": [0.5, None, 2.5], "s": ["a", "b", None], "d": pd.to_datetime(["2024-01-01", "2024-06-30", "2025-12-31"])})
    data = hypaxel.to_xlsx(df)
    back = hypaxel.read_dataframe(data)
    assert back["n"].tolist() == [1, 2, 3]
    assert back["s"].tolist()[:2] == ["a", "b"]
    assert back["d"].tolist() == df["d"].tolist()


def test_errors(tmp_path):
    with pytest.raises(FileNotFoundError):
        hypaxel.open_workbook(tmp_path / "missing.xlsx")
    with pytest.raises(XlsxError, match="not an XLSX workbook"):
        hypaxel.open_workbook(b"id,name\n1,Alice\n")
    with pytest.raises(XlsxError, match="legacy .xls"):
        hypaxel.open_workbook(bytes.fromhex("d0cf11e0a1b11ae1") + bytes(600))
    with pytest.raises(TypeError, match="binary mode"):
        hypaxel.open_workbook(io.StringIO("text"))

    data = build(lambda wb: wb.add_worksheet("Only").write_row([1]))
    with pytest.raises(XlsxError, match=r'no worksheet "Nope"; the workbook has \["Only"\]'):
        hypaxel.read_rows(data, "Nope")
    with pytest.raises(XlsxError, match="no worksheet at index 3"):
        hypaxel.read_rows(data, 3)

    wb = hypaxel.open_workbook(data)
    wb.close()
    with pytest.raises(ValueError, match="closed"):
        wb.rows()

    with pytest.raises(XlsxError, match="limit exceeded"):
        shared = build(lambda wb: wb.add_worksheet("S").write_rows([[f"string {i}"] for i in range(100)]), shared_strings=True)
        hypaxel.read_rows(shared, max_shared_strings_bytes=50)


def test_1904_dates():
    data = build(lambda wb: wb.add_worksheet("S").write_row([dt.date(2024, 2, 29)]), date_1904=True)
    with hypaxel.open_workbook(data) as wb:
        assert wb.date_1904
        assert list(wb.rows()) == [[dt.datetime(2024, 2, 29)]]


def test_reads_back_tables_row_properties_and_layout():
    def fill(wb):
        ws = wb.add_worksheet("Data", column_widths=[12.5, 30], row_outline_levels=2, outline_summary_above=True)
        ws.write_row(["Product", "Units & more", "Line\nbreak"])
        ws.write_row(["Widget", 3], outline_level=1)
        ws.write_row(["Gadget", 5], outline_level=2, hidden=True)
        ws.write_row(["Gizmo"], outline_level=1, collapsed=True, height=20.5)
        ws.skip_rows(2)
        ws.write_rows([[1, 2], [3, 4], [5, 6]])
        ws.add_table(0, 0, 3, 2, columns=["Product", "Units & more", "Line\nbreak"], name="Orders", style="TableStyleDark3",
                     row_stripes=False, column_stripes=True, first_column=True, last_column=True)
        ws.add_table(6, 0, 8, 1, header_row=False, style=None)
        wb.add_worksheet("Plain").write_row(["x"])

    data = build(fill)
    with hypaxel.open_workbook(data) as wb:
        assert wb.tables() == wb.tables("data") == [
            {"name": "Orders", "first_row": 0, "first_col": 0, "last_row": 3, "last_col": 2,
             "columns": ["Product", "Units & more", "Line\nbreak"], "style": "TableStyleDark3", "header_row": True,
             "autofilter": True, "row_stripes": False, "column_stripes": True, "first_column": True, "last_column": True,
             "totals_row": False},
            {"name": "Table2", "first_row": 6, "first_col": 0, "last_row": 8, "last_col": 1,
             "columns": ["Column1", "Column2"], "style": None, "header_row": False,
             "autofilter": False, "row_stripes": True, "column_stripes": False, "first_column": False, "last_column": False,
             "totals_row": False},
        ]
        assert wb.tables(1) == []
        with pytest.raises(XlsxError, match="no worksheet"):
            wb.tables("Missing")

        rows = wb.rows("Data")
        assert _columns(rows) == [(0, 0, 12.5, False), (1, 1, 30.0, False)]
        assert (rows.column_width(1), rows.column_width(2)) == (30.0, None)
        assert rows.column_hidden(1) is False and rows.column_hidden(2) is False
        assert rows.outline_summary_above is True and rows.row_outline_levels == 2
        assert (rows.row_index, rows.outline_level, rows.hidden, rows.collapsed, rows.height) == (None, 0, False, False, None)
        seen = [(rows.row_index, len(row), rows.outline_level, rows.hidden, rows.collapsed, rows.height) for row in rows]
        assert seen == [
            (0, 3, 0, False, False, None),
            (1, 2, 1, False, False, None),
            (2, 2, 2, True, False, None),
            (3, 1, 1, False, True, 20.5),
            (4, 0, 0, False, False, None),
            (5, 0, 0, False, False, None),
            (6, 2, 0, False, False, None),
            (7, 2, 0, False, False, None),
            (8, 2, 0, False, False, None),
        ]

        compact = wb.rows("Data", skip_empty=True)
        assert [compact.row_index for _ in compact] == [0, 1, 2, 3, 6, 7, 8]

        plain = wb.rows("Plain")
        assert plain.column_widths == [] and plain.outline_summary_above is False and plain.row_outline_levels == 0

    # A table read from a workbook can be written again with the same keys.
    table = hypaxel.open_workbook(data).tables()[0]
    position = [table.pop(key) for key in ("first_row", "first_col", "last_row", "last_col")]

    def copy(wb):
        ws = wb.add_worksheet("Copy")
        ws.write_rows([["Product", "Units & more", "Line\nbreak"], [1, 2, 3], [4, 5, 6], [7, 8, 9]])
        ws.add_table(*position, **table)

    assert hypaxel.open_workbook(build(copy)).tables()[0] == {**table, **dict(zip(("first_row", "first_col", "last_row", "last_col"), position))}


def test_reports_rows_without_values_on_request():
    def fill(wb):
        ws = wb.add_worksheet("Data", row_outline_levels=1)
        ws.write_row(["first"])
        ws.begin_row(height=40)
        ws.end_row()
        ws.skip_rows(2)
        ws.write_row([5])
        ws.begin_row(outline_level=1, hidden=True)
        ws.end_row()

    data = build(fill)

    def scan(**options):
        with hypaxel.open_workbook(data, include_empty_rows=options.pop("include", False)) as wb:
            rows = wb.rows(**options)
            return [(rows.row_index, row, rows.outline_level, rows.hidden, rows.height) for row in rows]

    assert scan() == [(0, ["first"], 0, False, None), (1, [], 0, False, None), (2, [], 0, False, None),
                      (3, [], 0, False, None), (4, [5], 0, False, None)]
    assert scan(include=True) == [(0, ["first"], 0, False, None), (1, [], 0, False, 40.0), (2, [], 0, False, None),
                                  (3, [], 0, False, None), (4, [5], 0, False, None), (5, [], 1, True, None)]
    assert [number for number, *_ in scan(include=True, skip_empty=True)] == [0, 4]
    assert hypaxel.read_rows(data, include_empty_rows=True)[-1] == []
    assert hypaxel.read_records(data, header_row=5, include_empty_rows=True) == []
    assert len(hypaxel.read_dataframe(data, header=False, include_empty_rows=True)) == 2


TESTDATA = os.path.join(os.path.dirname(__file__), "..", "..", "testdata", "reader")


@pytest.mark.parametrize("producer", ["excel", "libreoffice"])
def test_reads_tables_rows_and_layout_saved_by_other_applications(producer):
    styled = producer == "excel"
    # LibreOffice drops table styles and stores a height on every row.
    default_height = None if styled else 15.0
    with hypaxel.open_workbook(os.path.join(TESTDATA, f"{producer}.xlsx"), include_empty_rows=True) as wb:
        assert wb.sheet_names == ["Orders", "Plain"]
        assert wb.tables("Orders") == [
            {"name": "Orders", "first_row": 0, "first_col": 0, "last_row": 3, "last_col": 2,
             "columns": ["Product", "Units & more", "Price"], "style": "TableStyleDark3" if styled else None,
             "header_row": True, "autofilter": True, "row_stripes": False, "column_stripes": styled,
             "first_column": styled, "last_column": styled, "totals_row": False},
            {"name": "Table2", "first_row": 6, "first_col": 0, "last_row": 7, "last_col": 1,
             "columns": ["Column1", "Column2"], "style": None, "header_row": False, "autofilter": False,
             "row_stripes": styled, "column_stripes": False, "first_column": False, "last_column": False, "totals_row": False},
        ]
        assert wb.tables("Plain") == []

        rows = wb.rows("Orders", skip_empty=False)
        assert _columns(rows) == [(0, 0, 14.0, False), (1, 1, 22.5, False), (3, 3, 6.0, True)]
        assert rows.column_hidden(3) is True
        assert rows.outline_summary_above is True and rows.row_outline_levels == 2
        seen = [(rows.row_index, len(row), rows.outline_level, rows.hidden, rows.collapsed, rows.height) for row in rows]
        assert seen == [
            (0, 3, 0, False, False, default_height),
            (1, 3, 1, False, styled, default_height),
            (2, 3, 2, True, False, default_height),
            (3, 3, 1, False, True, 30.0),
            (4, 0, 0, False, False, None),
            (5, 0, 0, False, False, 45.0),
            (6, 2, 0, False, False, default_height),
            (7, 2, 0, False, False, default_height),
        ]


def test_skips_a_missing_table_part():
    # excel-missing-table.xlsx is excel.xlsx without the part of its second table; the relationship stays.
    with hypaxel.open_workbook(os.path.join(TESTDATA, "excel-missing-table.xlsx")) as wb:
        assert wb.tables("Orders") == [
            {"name": "Orders", "first_row": 0, "first_col": 0, "last_row": 3, "last_col": 2,
             "columns": ["Product", "Units & more", "Price"], "style": "TableStyleDark3",
             "header_row": True, "autofilter": True, "row_stripes": False, "column_stripes": True,
             "first_column": True, "last_column": True, "totals_row": False},
        ]
        assert wb.tables("Plain") == []


def test_tables_with_a_totals_row_cannot_be_written():
    wb = Writer()
    ws = wb.add_worksheet("Data")
    ws.write_rows([["a"], [1], [2]])
    with pytest.raises((XlsxError, ValueError), match="totals row"):
        ws.add_table(0, 0, 2, 0, columns=["a"], totals_row=True)


def test_reads_a_zero_width_column_saved_by_excel():
    with hypaxel.open_workbook(os.path.join(TESTDATA, "excel-zero-width.xlsx")) as wb:
        rows = wb.rows()
        assert [(c.first_column, c.width, c.hidden, c.visible) for c in rows.column_widths] == [(0, 10.5, False, True), (1, 0.0, True, False)]
        assert [rows.column_visible(c) for c in (0, 1, 2)] == [True, False, True]
        assert list(rows) == [["A", "B"]]


def test_reads_a_table_with_a_totals_row_saved_by_excel():
    with hypaxel.open_workbook(os.path.join(TESTDATA, "excel-totals.xlsx")) as wb:
        assert wb.sheet_names == ["Inventory"]
        assert wb.tables() == [{
            "name": "Table1", "first_row": 0, "first_col": 0, "last_row": 1001, "last_col": 10,
            "columns": ["SKU", "Item", "Group", "Vendor", "Cost", "Price",
                        "Opening", "Sold", "Closing", "Reorder", "Status"],
            "style": "TableStyleMedium2", "header_row": True, "autofilter": True, "row_stripes": True,
            "column_stripes": False, "first_column": False, "last_column": False, "totals_row": True,
        }]

        rows = wb.rows()
        widths = _columns(rows)
        assert len(widths) == 11
        assert (widths[0], widths[-1]) == ((0, 0, 11.6640625, False), (10, 10, 13.1640625, False))
        assert rows.outline_summary_above is False
        data = []
        for row in rows:
            assert (rows.outline_level, rows.hidden, rows.height) == (0, False, None)
            data.append(row)
        assert len(data) == 1002
        assert data[-1] == ["Total", None, None, None, 21.085, 33.736, None, 99696, None, 34500, 1000]


def test_reads_a_table_downloaded_from_google_sheets():
    with hypaxel.open_workbook(os.path.join(TESTDATA, "google-sheets.xlsx")) as wb:
        assert wb.sheet_names == ["Inventory"]
        # The file uses a custom table style and has no filter buttons.
        assert wb.tables() == [{
            "name": "Table1", "first_row": 0, "first_col": 0, "last_row": 902, "last_col": 10,
            "columns": ["SKU", "Item", "Group", "Vendor", "Cost", "Price", "Opening", "Sold", "Closing", "Reorder", "Status"],
            "style": "Inventory-style", "header_row": True, "autofilter": False, "row_stripes": True,
            "column_stripes": False, "first_column": True, "last_column": True, "totals_row": True,
        }]

        rows = wb.rows()
        widths = _columns(rows)
        assert len(widths) == 12
        assert (widths[0], widths[-1]) == ((0, 0, 11.63, False), (11, 25, 8.88, False))
        assert rows.column_width(19) == 8.88
        assert rows.outline_summary_above is False
        data = []
        for row in rows:
            assert (rows.outline_level, rows.hidden) == (0, False)
            assert rows.height == (None if rows.row_index == 0 else 15.75)
            data.append(row)
        assert len(data) == 903
        assert data[1][6] == 250 and type(data[1][6]) is int
        assert data[-1] == ["Total", None, None, None, 21.20421754, 33.92674806, None, 90058, None, 31060, 901]


def test_reads_a_sheet_exported_by_numbers():
    path = os.path.join(TESTDATA, "numbers.xlsx")
    with hypaxel.open_workbook(path, include_empty_rows=True) as wb:
        assert wb.sheet_names == ["Table and Chart"]
        # Numbers writes its table as plain cells, not as an Excel table.
        assert wb.tables() == []
        rows = wb.rows()
        assert _columns(rows) == [(0, 0, 24.6719, False), (1, 1, 18.3672, False), (2, 4, 18.7188, False), (5, 16383, 27.75, False)]
        assert (rows.outline_summary_above, rows.row_outline_levels) == (False, 0)
        seen = [(rows.row_index, rows.height, row) for row in rows]
        assert seen == [
            (0, 311.6, []),
            (1, 27.65, ["Table 1"]),
            (2, 20.25, [None, "Category A", "Category B"]),
            (3, 20.25, ["Item 1", 5, 7]),
            (4, 20.05, ["Item 2", 10, 8]),
            (5, 20.05, ["Item 3", 9, 15]),
            (6, 20.05, ["Item 4", 7, 12]),
            (7, 20.05, ["Item 5", 16, 21]),
        ]
    assert hypaxel.read_rows(path, skip_empty=True)[0] == ["Table 1"]


def test_table_names_that_look_like_excel_escapes_round_trip():
    def fill(wb):
        ws = wb.add_worksheet("S")
        ws.write_rows([["a_x0042_"], [1]])
        ws.add_table(0, 0, 1, 0, name="T_x0041_", columns=["a_x0042_"])

    table = hypaxel.open_workbook(build(fill)).tables()[0]
    assert (table["name"], table["columns"]) == ("T_x0041_", ["a_x0042_"])


def test_round_trips_custom_table_styles():
    def fill(wb):
        ws = wb.add_worksheet("S")
        ws.write_rows([["a", None, "b"], [1, None, 2]])
        ws.add_table(0, 0, 1, 0, columns=["a"], name="Branded", style="Brand & Co")
        ws.add_table(0, 2, 1, 2, columns=["b"], name="Plain", style="none")

    with hypaxel.open_workbook(build(fill)) as wb:
        assert [t["style"] for t in wb.tables()] == ["Brand & Co", None]


def _sheet_package(sheet_xml: str) -> bytes:
    import zipfile

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("_rels/.rels", '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>')
        z.writestr("xl/workbook.xml", '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="S" sheetId="1" r:id="rId1"/></sheets></workbook>')
        z.writestr("xl/_rels/workbook.xml.rels", '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>')
        z.writestr("xl/worksheets/sheet1.xml", sheet_xml)
    return buf.getvalue()


def _columns(rows):
    return [(c.first_column, c.last_column, c.width, c.hidden) for c in rows.column_widths]


def test_reports_hidden_columns_without_a_width():
    data = _sheet_package('<worksheet><cols><col min="1" max="1" width="9"/><col min="2" max="3" hidden="1"/><col min="4" max="4" style="1"/></cols><sheetData/></worksheet>')
    with hypaxel.open_workbook(data) as wb:
        rows = wb.rows()
        assert _columns(rows) == [(0, 0, 9.0, False), (1, 2, None, True)]
        assert (rows.column_width(1), rows.column_hidden(2), rows.column_hidden(3)) == (None, True, False)


def test_reports_zero_width_columns_as_not_visible():
    data = _sheet_package('<worksheet><cols><col min="1" max="1" width="0"/><col min="2" max="2" width="8" hidden="1"/><col min="3" max="3" width="8"/></cols><sheetData/></worksheet>')
    with hypaxel.open_workbook(data) as wb:
        rows = wb.rows()
        assert _columns(rows)[0] == (0, 0, 0.0, False)
        runs = rows.column_widths
        assert [(r.first_column, r.width, r.hidden, r.visible) for r in runs] == [(0, 0.0, False, False), (1, 8.0, True, False), (2, 8.0, False, True)]
        assert isinstance(runs[0], hypaxel.ColumnWidth) and runs[0] == rows.column_widths[0] and runs[0] != runs[1]
        assert repr(runs[0]) == "ColumnWidth(first_column=0, last_column=0, width=0.0, hidden=False, visible=False)"
        assert [(rows.column_hidden(c), rows.column_visible(c)) for c in (0, 1, 2, 3)] == [(False, False), (True, False), (False, True), (False, True)]


def test_applies_configured_limits():
    text = "x" * 100_000
    data = _sheet_package(f'<worksheet><sheetData><row r="1"><c t="inlineStr"><is><t>{text}</t></is></c><c t="inlineStr"><is><t>{text}</t></is></c></row></sheetData></worksheet>')
    assert len(hypaxel.read_rows(data)[0]) == 2
    with pytest.raises(XlsxError, match="max_token_bytes"):
        hypaxel.read_rows(data, max_token_bytes=1)
    with pytest.raises(XlsxError, match="max_row_text_bytes"):
        hypaxel.read_rows(data, max_row_text_bytes=199_999)
    for option in ["max_tables", "max_table_bytes", "max_token_bytes", "max_row_text_bytes"]:
        for value in [0, -1]:
            with pytest.raises(ValueError, match=f"{option} must be at least 1"):
                hypaxel.open_workbook(data, **{option: value})

    def fill(wb):
        ws = wb.add_worksheet("S")
        ws.write_rows([["a", None, "b"], [1, None, 2]])
        ws.add_table(0, 0, 1, 0, columns=["a"])
        ws.add_table(0, 2, 1, 2, columns=["b"])

    tables = build(fill)
    with hypaxel.open_workbook(tables, max_tables=1) as wb, pytest.raises(XlsxError, match="max_tables"):
        wb.tables()
    with hypaxel.open_workbook(tables, max_table_bytes=10) as wb, pytest.raises(XlsxError, match="max_table_bytes"):
        wb.tables()


@pytest.mark.parametrize("producer", ["excel", "libreoffice"])
def test_reads_merged_ranges_saved_by_other_applications(producer):
    # Excel keeps the file's (unsorted) order, LibreOffice sorts; both read the same.
    with hypaxel.open_workbook(os.path.join(TESTDATA, f"{producer}-merges.xlsx")) as wb:
        assert wb.merged_ranges("Sales") == [(0, 0, 0, 6), (1, 1, 1, 3), (1, 4, 1, 6)]
        assert wb.merged_ranges(1) == [(0, 0, 3, 0), (0, 3, 2, 5), (5, 1, 5, 2)]
        assert wb.merged_ranges() == wb.merged_ranges("sales")
        assert len(wb.tables("Sales")) == 1
        assert next(iter(wb.rows("Sales")))[0] is not None
        with pytest.raises(XlsxError, match='no worksheet "Missing"'):
            wb.merged_ranges("Missing")
        with pytest.raises(XlsxError, match="no worksheet at index 2"):
            wb.merged_ranges(2)
    with hypaxel.open_workbook(os.path.join(TESTDATA, "numbers.xlsx")) as wb:
        assert wb.merged_ranges() == [(1, 0, 1, 4)]


def test_writes_merged_ranges_read_from_a_workbook():
    with hypaxel.open_workbook(os.path.join(TESTDATA, "excel-merges.xlsx")) as wb:
        sheets = {name: wb.merged_ranges(name) for name in wb.sheet_names}

    def fill(w):
        for name, ranges in sheets.items():
            ws = w.add_worksheet(name)
            for merged in ranges:
                ws.merge_cells(*merged)

    with hypaxel.open_workbook(build(fill)) as wb:
        assert {name: wb.merged_ranges(name) for name in wb.sheet_names} == sheets


def _merges_sheet(merge_cells: str) -> bytes:
    return _sheet_package(f'<worksheet><sheetData><row r="1"><c r="A1"><v>1</v></c></row></sheetData>{merge_cells}<pageMargins left="0.7"/></worksheet>')


def test_merged_ranges_are_normalised_skipped_and_limited():
    data = _merges_sheet('<mergeCells count="4"><mergeCell ref="C5:A1"/><mergeCell ref="B7"/><mergeCell ref="D2:D2"/><mergeCell ref="A9:B9"/></mergeCells>')
    with hypaxel.open_workbook(data) as wb:
        assert wb.merged_ranges() == [(0, 0, 4, 2), (8, 0, 8, 1)]
        assert hypaxel.read_rows(data) == [[1]]
    with hypaxel.open_workbook(data, max_merged_ranges=2) as wb:
        assert len(wb.merged_ranges()) == 2
    with hypaxel.open_workbook(data, max_merged_ranges=1) as wb, pytest.raises(XlsxError, match="max_merged_ranges"):
        wb.merged_ranges()
    for value in [0, -1]:
        with pytest.raises(ValueError, match="max_merged_ranges must be at least 1"):
            hypaxel.open_workbook(data, max_merged_ranges=value)

    with hypaxel.open_workbook(_merges_sheet("")) as wb:
        assert wb.merged_ranges() == []
    with hypaxel.open_workbook(_merges_sheet('<mergeCells><mergeCell ref="nonsense"/></mergeCells>')) as wb:
        with pytest.raises(XlsxError, match="merged range"):
            wb.merged_ranges()
        assert list(wb.rows()) == [[1]]


def _grouped_workbook() -> bytes:
    w = Writer()
    ws = w.add_worksheet("Groups", row_outline_levels=1)
    ws.write_row(["Region", "Revenue"])
    ws.write_row(["Store A", 120], outline_level=1, hidden=True, height=20.5)
    ws.write_row(["Total", 120], collapsed=True)
    ws.skip_rows(1)
    ws.write_row(["after gap"])
    return w.finish()


def test_rows_with_properties_keep_them_after_collecting():
    rows = hypaxel.read_rows(_grouped_workbook(), with_properties=True)
    assert [type(r) for r in rows] == [hypaxel.Row] * 5
    assert [r.row_index for r in rows] == [0, 1, 2, 3, 4]
    assert [r.values for r in rows] == [["Region", "Revenue"], ["Store A", 120], ["Total", 120], [], ["after gap"]]
    assert [(r.outline_level, r.hidden, r.collapsed, r.height) for r in rows] == [
        (0, False, False, None),
        (1, True, False, 20.5),
        (0, False, True, None),
        (0, False, False, None),
        (0, False, False, None),
    ]
    second = rows[1]
    assert len(second) == 2 and second[0] == "Store A" and second[-1] == 120 and list(second) == ["Store A", 120]
    assert second[0:1] == ["Store A"]
    assert repr(second) == "Row(row_index=1, values=['Store A', 120], outline_level=1, hidden=True, collapsed=False, height=20.5)"


def test_rows_with_properties_skip_empty_and_reader_rows():
    rows = hypaxel.read_rows(_grouped_workbook(), skip_empty=True, with_properties=True)
    assert [r.row_index for r in rows] == [0, 1, 2, 4]
    with hypaxel.open_workbook(_grouped_workbook()) as wb:
        it = wb.rows("Groups", with_properties=True)
        first = next(it)
        assert (first.row_index, it.row_index) == (0, 0)
    assert hypaxel.read_rows(_grouped_workbook())[1] == ["Store A", 120], "plain rows stay lists"


def test_positions_are_zero_based_from_a1_to_xfd1048576():
    def fill(wb):
        ws = wb.add_worksheet("S")
        assert ws.row_count == 0
        ws.write_row(["Name", "Units"])
        ws.write_row(["a", 1])
        assert ws.row_count == 2
        ws.add_table(0, 0, 1, 1, columns=["Name", "Units"])
        ws.merge_cells(1_048_575, 16_382, 1_048_575, 16_383)
        for bad in [(0, 0, 1_048_576, 0), (0, 0, 0, 16_384), (1, 0, 0, 0), (-1, 0, 0, 0)]:
            with pytest.raises((XlsxError, ValueError, OverflowError)):
                ws.merge_cells(*bad)
            with pytest.raises((XlsxError, ValueError, OverflowError)):
                ws.autofilter(*bad)
            with pytest.raises((XlsxError, ValueError, OverflowError)):
                ws.add_table(*bad, header_row=False)

    data = build(fill)
    with hypaxel.open_workbook(data) as wb:
        assert wb.merged_ranges() == [(1_048_575, 16_382, 1_048_575, 16_383)]
        assert (wb.tables()[0]["first_row"], wb.tables()[0]["last_col"]) == (0, 1)
        rows = wb.rows()
        assert rows.row_index is None
        assert [(rows.row_index, row) for row in rows] == [(0, ["Name", "Units"]), (1, ["a", 1])]
    book = openpyxl.load_workbook(io.BytesIO(data))
    assert {r.coord for r in book["S"].merged_cells.ranges} == {"XFC1048576:XFD1048576"}

    assert (hypaxel.column_name(0), hypaxel.column_name(25), hypaxel.column_name(26), hypaxel.column_name(16_383)) == ("A", "Z", "AA", "XFD")
    with pytest.raises(ValueError):
        hypaxel.column_name(16_384)
    assert hypaxel.read_records(data, header_row=1) == [], "the second row is the header and no rows follow"
    assert hypaxel.read_records(data, header_row=0) == [{"Name": "a", "Units": 1}]
    with pytest.raises(ValueError, match="0-based"):
        hypaxel.read_records(data, header_row=-1)
