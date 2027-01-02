use std::fmt;

/// Errors produced while reading or writing a workbook.
///
/// When writing, cell-level problems (text too long, too many columns, …) do not interrupt the fast cell-writing
/// methods. They are recorded and returned by the next fallible call (`end_row`, `add_row`,
/// `finish`, …), so chained cell writes stay cheap and branch-free for the caller.
#[derive(Debug)]
#[non_exhaustive]
pub enum Error {
    /// Writing to the destination failed.
    Io(std::io::Error),
    /// Worksheet names must be 1–31 characters, without `: \ / ? * [ ]` and not starting or ending with `'`.
    InvalidSheetName(String),
    /// Worksheet names are unique (case-insensitive).
    DuplicateSheetName(String),
    /// Rows must be written in ascending order (0-based row indexes).
    RowOrder { row: u32, previous: u32 },
    /// Row indexes are limited to 0..1,048,576.
    RowOutOfRange(u64),
    /// A row cannot have more than 16,384 columns (0-based row index).
    TooManyColumns { row: u32 },
    /// A cell's text exceeds Excel's limit of 32,767 characters (0-based row and column index).
    TextTooLong { row: u32, column: u32, len: usize },
    /// Table names start with a letter, `_` or `\`, contain only letters, digits, `_` and `.`, and do
    /// not look like a cell reference.
    InvalidTableName(String),
    /// Table names are unique in the workbook (case-insensitive).
    DuplicateTableName(String),
    /// A range overlaps a table, merged range or auto filter it may not share cells with.
    OverlappingRange(&'static str),
    /// The style id belongs to a different writer.
    InvalidStyle(u32),
    /// An argument is outside its allowed range.
    InvalidArgument(&'static str),
    /// A workbook needs at least one visible worksheet.
    NoVisibleWorksheet,
    /// A value that cannot be written as a cell (e.g. a nested struct in serde mapping).
    Unsupported(String),
    /// Custom error raised by a `Serialize` implementation.
    Custom(String),
    /// The input is not an XLSX workbook (e.g. a legacy `.xls` file, an encrypted workbook or not a ZIP archive).
    InvalidFile(String),
    /// A part of the workbook is damaged or does not follow the Office Open XML format.
    Malformed {
        /// The package part, e.g. `xl/worksheets/sheet1.xml`.
        part: String,
        /// What is wrong with it.
        message: String,
    },
    /// No worksheet with this name or index exists.
    SheetNotFound(String),
    /// The input exceeds a configured or built-in safety limit (see `ReadOptions`).
    LimitExceeded(String),
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Error::Io(e) => write!(f, "I/O error: {e}"),
            Error::InvalidSheetName(n) => write!(f, "invalid worksheet name {n:?}"),
            Error::DuplicateSheetName(n) => write!(f, "a worksheet named {n:?} already exists"),
            Error::RowOrder { row, previous } => {
                write!(f, "rows must ascend: row index {row} follows row index {previous}")
            }
            Error::RowOutOfRange(r) => write!(f, "row index {r} is outside 0..1048576"),
            Error::TooManyColumns { row } => write!(f, "row index {row} exceeds 16384 columns"),
            Error::TextTooLong { row, column, len } => {
                let cell = crate::engine::cell_ref((*row).min(crate::MAX_ROWS - 1), (*column).min(crate::MAX_COLUMNS - 1));
                write!(f, "cell {cell} has {len} characters; the limit is 32767")
            }
            Error::InvalidTableName(n) => write!(f, "invalid table name {n:?}"),
            Error::DuplicateTableName(n) => write!(f, "a table named {n:?} already exists"),
            Error::OverlappingRange(m) => f.write_str(m),
            Error::InvalidStyle(i) => write!(f, "style id {i} does not belong to this writer"),
            Error::InvalidArgument(m) => f.write_str(m),
            Error::NoVisibleWorksheet => f.write_str("a workbook needs at least one visible worksheet"),
            Error::Unsupported(m) => write!(f, "unsupported value: {m}"),
            Error::Custom(m) => f.write_str(m),
            Error::InvalidFile(m) => write!(f, "not an XLSX workbook: {m}"),
            Error::Malformed { part, message } => write!(f, "malformed workbook part {part}: {message}"),
            Error::SheetNotFound(n) => write!(f, "no worksheet {n}"),
            Error::LimitExceeded(m) => write!(f, "limit exceeded: {m}"),
        }
    }
}

impl std::error::Error for Error {
    fn source(&self) -> Option<&(dyn std::error::Error + 'static)> {
        match self {
            Error::Io(e) => Some(e),
            _ => None,
        }
    }
}

impl From<std::io::Error> for Error {
    fn from(e: std::io::Error) -> Self {
        Error::Io(e)
    }
}

impl From<Error> for std::io::Error {
    fn from(e: Error) -> Self {
        match e {
            Error::Io(e) => e,
            other => std::io::Error::other(other),
        }
    }
}

/// Result alias for this crate.
pub type Result<T, E = Error> = std::result::Result<T, E>;
