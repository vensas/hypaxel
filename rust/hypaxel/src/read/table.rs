//! Reads a table part (`xl/tables/tableN.xml`) into the [`Table`] the writer accepts.

use std::borrow::Cow;
use std::io::Read;

use super::styles::parse_u32;
use super::xml::{Event, Tag, XmlReader, decode_into};
use crate::engine::{MAX_COLUMNS, MAX_ROWS};
use crate::error::{Error, Result};
use crate::table::{Table, TableStyle};

/// `budget` is the number of name bytes the caller still accepts; it is reduced by what the table
/// holds, plus 32 bytes per column.
pub(crate) fn parse<S: Read>(xml: &mut XmlReader<S>, budget: &mut usize) -> Result<Table> {
    let mut table: Option<Table> = None;
    loop {
        let (start, tag) = match xml.next()? {
            Event::Start(t) => (true, t),
            Event::Empty(t) => (false, t),
            Event::Eof => break,
            _ => continue,
        };
        let mut descend = false;
        let mut problem = None;
        let mut cost = 0;
        match (&mut table, tag.name) {
            (None, b"table") => match tag.attr(b"ref").and_then(parse_range) {
                Some((r1, c1, r2, c2)) => {
                    let mut t = Table::new(r1 - 1, c1 - 1, r2 - 1, c2 - 1).style(TableStyle::None).autofilter(false).row_stripes(false);
                    // Excel escapes table names like other text: `T_x0041_` is stored as `T_x005f_x0041_`.
                    t.name = text(&tag, b"displayName", true).or_else(|| text(&tag, b"name", true));
                    t.header_row = tag.attr(b"headerRowCount").is_none_or(|v| v.trim_ascii() != b"0");
                    t.totals_row = tag.attr(b"totalsRowCount").and_then(parse_u32).is_some_and(|n| n > 0);
                    cost = t.name.as_ref().map_or(0, String::len);
                    table = Some(t);
                    descend = true;
                }
                None => problem = Some("the table has no valid cell range"),
            },
            (None, _) => problem = Some("the part is not a table"),
            (Some(t), b"autoFilter") => t.autofilter = true,
            (Some(_), b"tableColumns") => descend = true,
            (Some(t), b"tableColumn") => {
                if t.columns.len() >= MAX_COLUMNS as usize {
                    problem = Some("the table has more than 16384 columns");
                } else {
                    let name = text(&tag, b"name", true).unwrap_or_default();
                    cost = name.len() + 32;
                    t.columns.push(Cow::Owned(name));
                }
            }
            (Some(t), b"tableStyleInfo") => {
                let name = text(&tag, b"name", false).unwrap_or_default();
                t.style = TableStyle::from_name(&name);
                if matches!(t.style, TableStyle::Custom(_)) {
                    cost = name.len();
                }
                t.row_stripes = flag(&tag, b"showRowStripes");
                t.column_stripes = flag(&tag, b"showColumnStripes");
                t.first_column_highlight = flag(&tag, b"showFirstColumn");
                t.last_column_highlight = flag(&tag, b"showLastColumn");
            }
            _ => {}
        }
        if let Some(problem) = problem {
            return Err(xml.malformed(problem));
        }
        *budget = budget.checked_sub(cost).ok_or_else(|| {
            Error::LimitExceeded("the tables of a worksheet hold more names than allowed (ReadOptions::max_table_bytes)".into())
        })?;
        if start && !descend {
            xml.skip_element()?;
        }
    }
    table.ok_or_else(|| xml.malformed("the part is not a table"))
}

fn text(tag: &Tag<'_>, name: &[u8], excel_escapes: bool) -> Option<String> {
    let mut out = String::new();
    decode_into(&mut out, tag.attr(name)?, true, excel_escapes).ok()?;
    Some(out)
}

fn flag(tag: &Tag<'_>, name: &[u8]) -> bool {
    is_true(tag.attr(name))
}

pub(crate) fn is_true(raw: Option<&[u8]>) -> bool {
    matches!(raw.map(<[u8]>::trim_ascii), Some(b"1" | b"true"))
}

/// Parses `A1:C10` (or a single cell) into `(first row, first column, last row, last column)`.
fn parse_range(raw: &[u8]) -> Option<(u32, u32, u32, u32)> {
    parse_corners(raw).filter(|&(r1, c1, r2, c2)| r1 <= r2 && c1 <= c2)
}

/// Parses `A1:C10` (or a single cell) into the `(row, column, row, column)` of its two corners, in
/// the order they are written.
pub(crate) fn parse_corners(raw: &[u8]) -> Option<(u32, u32, u32, u32)> {
    let raw = raw.trim_ascii();
    let (first, last) = match raw.iter().position(|&b| b == b':') {
        Some(i) => (&raw[..i], &raw[i + 1..]),
        None => (raw, raw),
    };
    let (r1, c1) = parse_cell(first)?;
    let (r2, c2) = parse_cell(last)?;
    Some((r1, c1, r2, c2))
}

fn parse_cell(raw: &[u8]) -> Option<(u32, u32)> {
    let mut column = 0u32;
    let mut row = 0u32;
    let mut letters = 0;
    let mut digits = 0;
    for &b in raw {
        match b {
            b'$' => {}
            b'A'..=b'Z' | b'a'..=b'z' if digits == 0 && letters < 3 => {
                letters += 1;
                column = column * 26 + (b.to_ascii_uppercase() - b'A' + 1) as u32;
            }
            b'0'..=b'9' if letters > 0 && digits < 7 => {
                digits += 1;
                row = row * 10 + (b - b'0') as u32;
            }
            _ => return None,
        }
    }
    ((1..=MAX_ROWS).contains(&row) && (1..=MAX_COLUMNS).contains(&column)).then_some((row, column))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_ranges() {
        assert_eq!(parse_range(b"A1:C10"), Some((1, 1, 10, 3)));
        assert_eq!(parse_range(b"$B$2:$XFD$1048576"), Some((2, 2, 1_048_576, 16_384)));
        assert_eq!(parse_range(b"d4"), Some((4, 4, 4, 4)));
        assert_eq!(parse_corners(b"C3:A1"), Some((3, 3, 1, 1)));
        for bad in ["", "A", "1", "A0", "XFE1", "A1048577", "C3:A1", "A1:B", "A1:B2:C3", "1A"] {
            assert_eq!(parse_range(bad.as_bytes()), None, "{bad}");
        }
    }

    #[test]
    fn maps_style_names() {
        assert_eq!(TableStyle::from_name("TableStyleMedium9"), TableStyle::Medium(9));
        assert_eq!(TableStyle::from_name(" TableStyleLight21 "), TableStyle::Light(21));
        assert_eq!(TableStyle::from_name("TableStyleDark11"), TableStyle::Dark(11));
        assert_eq!(TableStyle::from_name(""), TableStyle::None);
        for custom in ["TableStyleDark12", "TableStyleMedium", "My Style", "PivotStyleLight16", " padded "] {
            assert_eq!(TableStyle::from_name(custom), TableStyle::Custom(custom.into()), "{custom}");
        }
    }

    #[test]
    fn parses_typed_style_names() {
        assert_eq!(TableStyle::parse("TableStyleMedium9"), Some(TableStyle::Medium(9)));
        assert_eq!(TableStyle::parse("Brand"), Some(TableStyle::Custom("Brand".into())));
        assert_eq!(TableStyle::parse("Table"), Some(TableStyle::Custom("Table".into())));
        assert_eq!(TableStyle::parse(""), Some(TableStyle::None));
        for typo in ["TableStyleMedium29", "TableStyleMeduim2", "tablestylemedium2", " TableStyleDark0", "TABLESTYLE", "TableStyleÜ"] {
            assert_eq!(TableStyle::parse(typo), None, "{typo}");
        }
    }
}
