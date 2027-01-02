import datetime as dt
import io
import os
import zipfile

import openpyxl
import pytest

import hypaxel
from hypaxel import Writer, XlsxError

TESTDATA = os.path.join(os.path.dirname(__file__), "..", "..", "testdata", "reader")
UTC = dt.timezone.utc

FULL = dict(
    title='Orders <2024> & "more"',
    subject="Subject",
    author="Author",
    keywords="a; b",
    description="line one\nline two",
    category="Category",
    status="Final",
    last_modified_by="Editor",
    company="Company",
    manager="Manager",
    application="Report service",
    created=dt.datetime(2024, 5, 1, 12, 0, 0, tzinfo=UTC),
    modified=dt.datetime(2024, 5, 2, 8, 30, 15, tzinfo=UTC),
    custom={"Text": "value 😀", "Number": 1.5, "Yes": True, "When": dt.datetime(2026, 4, 1, tzinfo=UTC)},
)


def write(**properties) -> bytes:
    w = Writer()
    if properties:
        w.set_properties(**properties)
    w.add_worksheet("Data").write_row(["a", 1])
    return w.finish()


def read(data: bytes) -> dict:
    return hypaxel.open_workbook(data).properties


def parts(data: bytes) -> list[str]:
    return zipfile.ZipFile(io.BytesIO(data)).namelist()


def test_round_trip():
    assert read(write(**FULL)) == FULL


def test_read_dict_can_be_written_again():
    props = read(write(**FULL))
    assert read(write(**props)) == FULL


def test_no_properties_leave_the_output_unchanged():
    plain = write()
    w = Writer()
    w.set_properties()
    w.add_worksheet("Data").write_row(["a", 1])
    assert w.finish() == plain
    assert not any(p.startswith("docProps/") for p in parts(plain))
    empty = read(plain)
    assert empty["custom"] == {} and all(v is None for k, v in empty.items() if k != "custom")


def test_only_parts_in_use_are_written():
    names = parts(write(title="t"))
    assert "docProps/core.xml" in names and "docProps/app.xml" not in names and "docProps/custom.xml" not in names


def test_fixed_dates_give_identical_files():
    assert write(**FULL) == write(**FULL)


def test_dates_are_converted_to_utc():
    cet = dt.timezone(dt.timedelta(hours=2))
    props = read(write(created=dt.datetime(2024, 5, 1, 14, 0, 0, 999_999, tzinfo=cet), modified=dt.date(2024, 5, 3)))
    assert props["created"] == dt.datetime(2024, 5, 1, 12, 0, 0, tzinfo=UTC)
    assert props["modified"] == dt.datetime(2024, 5, 3, tzinfo=UTC)
    naive = read(write(created=dt.datetime(2024, 5, 1, 12, 0, 0)))
    assert naive["created"] == dt.datetime(2024, 5, 1, 12, 0, 0, tzinfo=UTC)


def test_integers_read_back_as_floats():
    assert read(write(custom={"Revision": 7}))["custom"] == {"Revision": 7.0}


def test_openpyxl_reads_the_properties():
    wb = openpyxl.load_workbook(io.BytesIO(write(**FULL)))
    p = wb.properties
    assert (p.title, p.creator, p.keywords, p.category, p.contentStatus, p.lastModifiedBy) == (
        FULL["title"], "Author", "a; b", "Category", "Final", "Editor")
    assert p.created == dt.datetime(2024, 5, 1, 12, 0, 0)
    custom = {prop.name: prop.value for prop in wb.custom_doc_props.props}
    assert custom["Text"] == "value 😀" and custom["Number"] == 1.5 and custom["Yes"] is True


@pytest.mark.parametrize(
    "kwargs, error",
    [
        (dict(title="bell\x07"), XlsxError),
        (dict(title=1), TypeError),
        (dict(created="2024-05-01"), TypeError),
        (dict(custom={"": 1}), XlsxError),
        (dict(custom={"n": float("nan")}), XlsxError),
        (dict(custom={"n": [1]}), TypeError),
        (dict(custom={"A": 1, "a": 2}), ValueError),
        (dict(colour="red"), TypeError),
    ],
)
def test_invalid_properties_are_rejected(kwargs, error):
    w = Writer()
    with pytest.raises(error):
        w.set_properties(**kwargs)


def test_reads_properties_saved_by_libreoffice():
    with hypaxel.open_workbook(os.path.join(TESTDATA, "libreoffice-properties.xlsx")) as r:
        p = r.properties
        assert next(iter(r.rows())) == ["Order", "Amount"]
    assert p["title"] == "Quarterly orders" and p["keywords"] == "orders export"
    assert p["last_modified_by"] is None and p["company"] == "Example Corp"
    assert p["created"] == dt.datetime(2026, 3, 14, 9, 26, 53, tzinfo=UTC)
    assert p["custom"] == {
        "Approved": True,
        "Department": "Sales",
        "Due": dt.datetime(2026, 4, 1, tzinfo=UTC),
        "Ratio": 0.25,
        "Revision": 7.0,
    }


def test_reads_properties_saved_by_excel_and_google_sheets():
    p = hypaxel.open_workbook(os.path.join(TESTDATA, "excel.xlsx")).properties
    assert p["application"] == "Microsoft Macintosh Excel" and p["author"] is None
    assert p["created"] == dt.datetime(2026, 11, 21, 19, 7, 28, tzinfo=UTC)
    g = hypaxel.open_workbook(os.path.join(TESTDATA, "google-sheets.xlsx")).properties
    assert g["custom"] == {} and all(v is None for k, v in g.items() if k != "custom")
