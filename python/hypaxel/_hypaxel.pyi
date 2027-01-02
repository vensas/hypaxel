from os import PathLike
import datetime
from typing import IO, Any, Generic, Iterator, Iterable, Literal, Mapping, Optional, Sequence, TypeVar, Union, final, overload

CONTENT_TYPE: str
MAX_ROWS: int
MAX_COLUMNS: int

BorderName = Literal[
    "none", "thin", "medium", "dashed", "dotted", "thick", "double", "hair", "medium_dashed",
    "dash_dot", "medium_dash_dot", "dash_dot_dot", "medium_dash_dot_dot", "slant_dash_dot",
]
HAlignName = Literal["general", "left", "center", "right", "fill", "justify", "center_continuous", "distributed"]
VAlignName = Literal["bottom", "top", "center", "justify", "distributed"]

class XlsxError(Exception): ...

@final
class Style:
    """A cell format created by :meth:`Writer.add_style`."""

@final
class Formula:
    formula: str
    def __init__(self, formula: str) -> None: ...

@final
class Styled:
    value: Any
    style: Style
    def __init__(self, value: Any, style: Style) -> None: ...

@final
class Writer:
    def __init__(
        self,
        dest: Union[str, PathLike[str], IO[bytes], None] = None,
        *,
        compression_level: int = 1,
        shared_strings: bool = False,
        flush_threshold: int = 65536,
        date_1904: bool = False,
    ) -> None: ...
    def add_style(
        self,
        *,
        bold: bool = False,
        italic: bool = False,
        underline: bool = False,
        strikethrough: bool = False,
        font_name: Optional[str] = None,
        font_size: Optional[float] = None,
        font_color: Optional[str] = None,
        fill: Optional[str] = None,
        border: Optional[BorderName] = None,
        border_color: Optional[str] = None,
        border_bottom: Optional[BorderName] = None,
        align: Optional[HAlignName] = None,
        valign: Optional[VAlignName] = None,
        wrap: bool = False,
        indent: int = 0,
        rotation: int = 0,
        num_format: Optional[str] = None,
    ) -> Style: ...
    def add_worksheet(
        self,
        name: str,
        *,
        freeze_rows: int = 0,
        freeze_columns: int = 0,
        column_widths: Optional[Sequence[float]] = None,
        hidden: bool = False,
        show_grid_lines: bool = True,
        tab_color: Optional[str] = None,
        autofit: bool = False,
        autofit_sample_rows: int = 1000,
        autofit_max_width: float = 255.0,
        row_outline_levels: int = 0,
        outline_summary_above: bool = False,
    ) -> Worksheet: ...
    def drain(self) -> bytes: ...
    def set_properties(
        self,
        *,
        title: Optional[str] = None,
        subject: Optional[str] = None,
        author: Optional[str] = None,
        keywords: Optional[str] = None,
        description: Optional[str] = None,
        category: Optional[str] = None,
        status: Optional[str] = None,
        last_modified_by: Optional[str] = None,
        company: Optional[str] = None,
        manager: Optional[str] = None,
        application: Optional[str] = None,
        created: Union[datetime.datetime, datetime.date, None] = None,
        modified: Union[datetime.datetime, datetime.date, None] = None,
        custom: Optional[Mapping[str, Union[str, int, float, bool, datetime.datetime, datetime.date]]] = None,
    ) -> None: ...
    def finish(self) -> Optional[bytes]: ...
    @property
    def finished(self) -> bool: ...
    def __enter__(self) -> Writer: ...
    def __exit__(self, exc_type: Any = None, exc: Any = None, tb: Any = None) -> bool: ...

@final
class Worksheet:
    @property
    def name(self) -> str: ...
    @property
    def row(self) -> int: ...
    def write_row(
        self,
        values: Iterable[Any],
        style: Optional[Style] = None,
        *,
        height: Optional[float] = None,
        outline_level: int = 0,
        hidden: bool = False,
        collapsed: bool = False,
    ) -> None: ...
    def write_rows(self, rows: Iterable[Iterable[Any]], style: Optional[Style] = None) -> int: ...
    def write_columns(self, columns: Sequence[list[Any]], styles: Optional[Sequence[Optional[Style]]] = None, nan_as_empty: bool = True) -> int: ...
    def write_dicts(self, records: Iterable[Mapping[str, Any]], keys: Sequence[str], styles: Optional[Sequence[Optional[Style]]] = None) -> int: ...
    def write(self, value: Any, style: Optional[Style] = None) -> None: ...
    def end_row(self) -> None: ...
    def begin_row(
        self,
        height: Optional[float] = None,
        style: Optional[Style] = None,
        *,
        outline_level: int = 0,
        hidden: bool = False,
        collapsed: bool = False,
    ) -> None: ...
    def skip_cells(self, count: int = 1) -> None: ...
    def skip_rows(self, count: int = 1) -> None: ...
    def merge_cells(self, first_row: int, first_col: int, last_row: int, last_col: int) -> None: ...
    def autofilter(self, first_row: int, first_col: int, last_row: int, last_col: int) -> None: ...
    def add_table(
        self,
        first_row: int,
        first_col: int,
        last_row: int,
        last_col: int,
        *,
        columns: Optional[Sequence[str]] = None,
        name: Optional[str] = None,
        style: Optional[str] = "TableStyleMedium2",
        header_row: bool = True,
        autofilter: bool = True,
        row_stripes: bool = True,
        column_stripes: bool = False,
        first_column: bool = False,
        last_column: bool = False,
        totals_row: bool = False,
    ) -> None: ...

CellValue = Union[str, int, float, bool, datetime.datetime, datetime.time, datetime.timedelta, None]

@final
class Reader:
    """Reads an XLSX workbook; rows are streamed. Use :func:`hypaxel.open_workbook`."""
    def __init__(
        self,
        source: Union[str, PathLike[str], bytes, IO[bytes]],
        *,
        max_shared_strings_bytes: int = 1073741824,
        include_empty_rows: bool = False,
        max_tables: int = 4096,
        max_table_bytes: int = 67108864,
        max_merged_ranges: int = 1048576,
        max_token_bytes: int = 16777216,
        max_row_text_bytes: int = 268435456,
    ) -> None: ...
    @property
    def sheet_names(self) -> list[str]: ...
    @property
    def sheets(self) -> list[dict[str, str]]: ...
    @property
    def date_1904(self) -> bool: ...
    def tables(self, sheet: Union[str, int, None] = None) -> list[dict[str, Any]]: ...
    def merged_ranges(self, sheet: Union[str, int, None] = None) -> list[tuple[int, int, int, int]]: ...
    @property
    def properties(self) -> dict[str, Any]: ...
    @overload
    def rows(
        self, sheet: Union[str, int, None] = None, *, skip_empty: bool = False, with_properties: Literal[False] = False
    ) -> RowIterator[list[CellValue]]: ...
    @overload
    def rows(self, sheet: Union[str, int, None] = None, *, skip_empty: bool = False, with_properties: Literal[True]) -> RowIterator[Row]: ...
    def close(self) -> None: ...
    def __enter__(self) -> Reader: ...
    def __exit__(self, *args: Any) -> None: ...

@final
class ColumnWidth:
    @property
    def first_column(self) -> int: ...
    @property
    def last_column(self) -> int: ...
    @property
    def width(self) -> Optional[float]: ...
    @property
    def hidden(self) -> bool: ...
    @property
    def visible(self) -> bool: ...

@final
class Row:
    """A row with its properties; see :func:`hypaxel.iter_rows` with ``with_properties=True``."""
    @property
    def values(self) -> list[CellValue]: ...
    @property
    def row_number(self) -> int: ...
    @property
    def outline_level(self) -> int: ...
    @property
    def hidden(self) -> bool: ...
    @property
    def collapsed(self) -> bool: ...
    @property
    def height(self) -> Optional[float]: ...
    def get(self, column: int) -> CellValue:
        """The value in a 1-based column (1 = A), or None if empty or out of range."""
        ...
    def __len__(self) -> int: ...
    @overload
    def __getitem__(self, index: int) -> CellValue: ...
    @overload
    def __getitem__(self, index: slice) -> list[CellValue]: ...
    def __iter__(self) -> Iterator[CellValue]: ...

_R = TypeVar("_R", list[CellValue], Row)

@final
class RowIterator(Generic[_R]):
    def __iter__(self) -> Iterator[_R]: ...
    def __next__(self) -> _R: ...
    @property
    def row_number(self) -> int: ...
    @property
    def outline_level(self) -> int: ...
    @property
    def hidden(self) -> bool: ...
    @property
    def collapsed(self) -> bool: ...
    @property
    def height(self) -> Optional[float]: ...
    @property
    def column_widths(self) -> list[ColumnWidth]: ...
    def column_width(self, column: int) -> Optional[float]: ...
    def column_hidden(self, column: int) -> bool: ...
    def column_visible(self, column: int) -> bool: ...
    @property
    def outline_summary_above(self) -> bool: ...
    @property
    def row_outline_levels(self) -> int: ...

def column_name(column: int) -> str: ...
