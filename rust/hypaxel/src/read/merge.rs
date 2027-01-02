//! Reads the merged ranges of a worksheet part in a pass of its own that skips the cell data.

use std::io::Read;

use super::table::parse_corners;
use super::xml::{Event, XmlReader};
use crate::error::{Error, Result};

/// A range of merged cells (0-based, inclusive: A1:C5 is rows 0..=4, columns 0..=2), in the shape
/// that [`Sheet::merge_cells`](crate::Sheet::merge_cells) accepts.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct MergedRange {
    first_row: u32,
    first_column: u32,
    last_row: u32,
    last_column: u32,
}

impl MergedRange {
    /// 0-based index of the first row.
    pub fn first_row(&self) -> u32 {
        self.first_row - 1
    }

    /// 0-based index of the first column (0 = A).
    pub fn first_column(&self) -> u32 {
        self.first_column - 1
    }

    /// 0-based index of the last row, inclusive.
    pub fn last_row(&self) -> u32 {
        self.last_row - 1
    }

    /// 0-based index of the last column, inclusive.
    pub fn last_column(&self) -> u32 {
        self.last_column - 1
    }
}

/// Reads the `<mergeCells>` of a worksheet part, sorted from top to bottom, then left to right;
/// ranges with the same first cell keep the order of the file.
pub(crate) fn parse<S: Read>(xml: &mut XmlReader<S>, max: usize) -> Result<Vec<MergedRange>> {
    let mut ranges = Vec::new();
    let mut root = true;
    loop {
        let (start, name) = match xml.next()? {
            Event::Start(t) => (true, t.name),
            Event::Empty(t) => (false, t.name),
            Event::Eof => break,
            _ => continue,
        };
        if std::mem::take(&mut root) {
            if start {
                continue;
            }
            break;
        }
        match name {
            b"sheetData" if start => xml.skip_to_end_of(b"sheetData")?,
            b"mergeCells" if start => {
                read_merge_cells(xml, max, &mut ranges)?;
                xml.drain()?;
                break;
            }
            _ if start => xml.skip_element()?,
            _ => {}
        }
    }
    ranges.sort_by_key(|m| (m.first_row, m.first_column));
    Ok(ranges)
}

fn read_merge_cells<S: Read>(xml: &mut XmlReader<S>, max: usize, ranges: &mut Vec<MergedRange>) -> Result<()> {
    loop {
        let (start, corners) = match xml.next()? {
            Event::Start(t) if t.name == b"mergeCell" => (true, t.attr(b"ref").and_then(parse_corners)),
            Event::Empty(t) if t.name == b"mergeCell" => (false, t.attr(b"ref").and_then(parse_corners)),
            Event::Start(_) => {
                xml.skip_element()?;
                continue;
            }
            Event::End(_) => return Ok(()),
            _ => continue,
        };
        let (r1, c1, r2, c2) = corners.ok_or_else(|| xml.malformed("a merged range has no valid cell reference"))?;
        if start {
            xml.skip_element()?;
        }
        if (r1, c1) == (r2, c2) {
            continue;
        }
        if ranges.len() >= max {
            return Err(Error::LimitExceeded(format!("{} has more than {max} merged ranges (ReadOptions::max_merged_ranges)", xml.part())));
        }
        ranges.push(MergedRange { first_row: r1.min(r2), first_column: c1.min(c2), last_row: r1.max(r2), last_column: c1.max(c2) });
    }
}
