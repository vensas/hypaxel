//! Document properties: the core (`docProps/core.xml`), extended (`docProps/app.xml`) and custom
//! (`docProps/custom.xml`) properties that file managers, SharePoint and search show.

use std::fmt;

use crate::error::{Error, Result};
use crate::xml;

/// A point in time in UTC, to the second, as document properties store it.
///
/// Years 1 to 9999 are supported. With the `chrono` feature it converts from and to
/// `chrono::DateTime`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, PartialOrd, Ord, Hash)]
pub struct PropertyDate {
    unix_seconds: i64,
}

/// Seconds from 1970-01-01 to 0001-01-01 and to 10000-01-01.
const MIN_UNIX: i64 = -62_135_596_800;
const MAX_UNIX: i64 = 253_402_300_800;

impl PropertyDate {
    /// The date `unix_seconds` after 1970-01-01T00:00:00Z, or `None` outside years 1 to 9999.
    pub fn from_unix_seconds(unix_seconds: i64) -> Option<Self> {
        (MIN_UNIX..MAX_UNIX).contains(&unix_seconds).then_some(PropertyDate { unix_seconds })
    }

    /// The date from UTC calendar fields, or `None` if a field is out of range.
    pub fn from_ymd_hms(year: i32, month: u32, day: u32, hour: u32, minute: u32, second: u32) -> Option<Self> {
        if !(1..=9999).contains(&year) || !(1..=12).contains(&month) || day == 0 || day > days_in_month(year, month) {
            return None;
        }
        if hour > 23 || minute > 59 || second > 59 {
            return None;
        }
        let days = days_from_civil(year, month, day);
        Some(PropertyDate { unix_seconds: days * 86_400 + i64::from(hour * 3600 + minute * 60 + second) })
    }

    /// Seconds since 1970-01-01T00:00:00Z.
    pub fn unix_seconds(&self) -> i64 {
        self.unix_seconds
    }

    /// `(year, month, day, hour, minute, second)` in UTC.
    pub fn to_ymd_hms(&self) -> (i32, u32, u32, u32, u32, u32) {
        let days = self.unix_seconds.div_euclid(86_400);
        let secs = self.unix_seconds.rem_euclid(86_400) as u32;
        let (y, m, d) = civil_from_days(days);
        (y, m, d, secs / 3600, secs / 60 % 60, secs % 60)
    }

    /// Parses a W3CDTF date as the properties parts store it: `2024-05-01T12:30:00Z`, with
    /// optional fractional seconds (dropped) and a `Z`, `+hh:mm` or `-hh:mm` offset (a missing
    /// offset is read as UTC), or a date alone, a year and month, or a year.
    pub fn parse(text: &str) -> Option<Self> {
        let s = text.trim().as_bytes();
        let num = |from: usize, len: usize| -> Option<u32> {
            let digits = s.get(from..from + len)?;
            digits.iter().all(u8::is_ascii_digit).then(|| digits.iter().fold(0, |n, d| n * 10 + u32::from(d - b'0')))
        };
        let year = num(0, 4)? as i32;
        let (mut month, mut day) = (1, 1);
        let mut at = 4;
        if s.get(at) == Some(&b'-') {
            month = num(5, 2)?;
            at = 7;
            if s.get(at) == Some(&b'-') {
                day = num(8, 2)?;
                at = 10;
            }
        }
        let (mut hour, mut minute, mut second, mut offset) = (0, 0, 0, 0i64);
        if matches!(s.get(at), Some(b'T' | b't' | b' ')) && at == 10 {
            hour = num(11, 2)?;
            if s.get(13) != Some(&b':') {
                return None;
            }
            minute = num(14, 2)?;
            at = 16;
            if s.get(at) == Some(&b':') {
                second = num(17, 2)?;
                at = 19;
                if s.get(at) == Some(&b'.') {
                    at += 1;
                    let start = at;
                    while s.get(at).is_some_and(u8::is_ascii_digit) {
                        at += 1;
                    }
                    if at == start {
                        return None;
                    }
                }
            }
            match s.get(at) {
                None => {}
                Some(b'Z' | b'z') => at += 1,
                Some(&sign @ (b'+' | b'-')) => {
                    let (oh, om) = (num(at + 1, 2)?, num(at + 4, 2)?);
                    if s.get(at + 3) != Some(&b':') || oh > 23 || om > 59 {
                        return None;
                    }
                    let minutes = i64::from(oh * 60 + om);
                    offset = if sign == b'+' { minutes } else { -minutes };
                    at += 6;
                }
                Some(_) => return None,
            }
        }
        if at != s.len() {
            return None;
        }
        // 24:00:00 is not accepted; a leap second (:60) is read as :59.
        if second > 60 {
            return None;
        }
        let local = PropertyDate::from_ymd_hms(year, month, day, hour, minute, second.min(59))?;
        PropertyDate::from_unix_seconds(local.unix_seconds - offset * 60)
    }

    fn write(&self, out: &mut Vec<u8>) {
        let (y, m, d, h, mi, s) = self.to_ymd_hms();
        let two = |n: u32, out: &mut Vec<u8>| {
            out.push(b'0' + (n / 10) as u8);
            out.push(b'0' + (n % 10) as u8);
        };
        let y = y as u32;
        two(y / 100, out);
        two(y % 100, out);
        out.push(b'-');
        two(m, out);
        out.push(b'-');
        two(d, out);
        out.push(b'T');
        two(h, out);
        out.push(b':');
        two(mi, out);
        out.push(b':');
        two(s, out);
        out.push(b'Z');
    }
}

impl fmt::Display for PropertyDate {
    /// `2024-05-01T12:30:00Z`
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let mut out = Vec::with_capacity(20);
        self.write(&mut out);
        f.write_str(std::str::from_utf8(&out).map_err(|_| fmt::Error)?)
    }
}

fn is_leap(year: i32) -> bool {
    year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
}

fn days_in_month(year: i32, month: u32) -> u32 {
    match month {
        2 if is_leap(year) => 29,
        2 => 28,
        4 | 6 | 9 | 11 => 30,
        _ => 31,
    }
}

/// Days from 1970-01-01 (Howard Hinnant's `days_from_civil`).
fn days_from_civil(year: i32, month: u32, day: u32) -> i64 {
    let y = i64::from(year) - i64::from(month <= 2);
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let m = i64::from(month);
    let doy = (153 * (if m > 2 { m - 3 } else { m + 9 }) + 2) / 5 + i64::from(day) - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

fn civil_from_days(days: i64) -> (i32, u32, u32) {
    let z = days + 719_468;
    let era = z.div_euclid(146_097);
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let day = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let month = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    let year = yoe + era * 400 + i64::from(month <= 2);
    (year as i32, month, day)
}

#[cfg(feature = "chrono")]
mod chrono_support {
    use chrono::{DateTime, TimeZone, Utc};

    use super::PropertyDate;

    impl<Tz: TimeZone> TryFrom<DateTime<Tz>> for PropertyDate {
        type Error = crate::Error;

        /// Fails with [`Error::InvalidArgument`](crate::Error::InvalidArgument) outside years 1 to
        /// 9999. Fractions of a second are dropped.
        fn try_from(value: DateTime<Tz>) -> crate::Result<Self> {
            PropertyDate::from_unix_seconds(value.timestamp())
                .ok_or(crate::Error::InvalidArgument("a property date must lie in the years 1 to 9999"))
        }
    }

    impl From<PropertyDate> for DateTime<Utc> {
        fn from(value: PropertyDate) -> Self {
            DateTime::from_timestamp(value.unix_seconds(), 0).expect("years 1 to 9999 are in chrono's range")
        }
    }
}

/// The value of a custom document property.
#[derive(Debug, Clone, PartialEq)]
#[non_exhaustive]
pub enum CustomValue {
    Text(String),
    /// Written as a double (`vt:r8`). Integer types in files are read as numbers too.
    Number(f64),
    Bool(bool),
    Date(PropertyDate),
}

impl From<&str> for CustomValue {
    fn from(value: &str) -> Self {
        CustomValue::Text(value.to_string())
    }
}

impl From<String> for CustomValue {
    fn from(value: String) -> Self {
        CustomValue::Text(value)
    }
}

impl From<f64> for CustomValue {
    fn from(value: f64) -> Self {
        CustomValue::Number(value)
    }
}

impl From<i32> for CustomValue {
    fn from(value: i32) -> Self {
        CustomValue::Number(f64::from(value))
    }
}

impl From<bool> for CustomValue {
    fn from(value: bool) -> Self {
        CustomValue::Bool(value)
    }
}

impl From<PropertyDate> for CustomValue {
    fn from(value: PropertyDate) -> Self {
        CustomValue::Date(value)
    }
}

/// The core, extended and custom document properties of a workbook.
///
/// Set them with [`XlsxWriter::set_properties`](crate::XlsxWriter::set_properties); read them with
/// [`XlsxReader::properties`](crate::XlsxReader::properties). Fields left at `None` are not
/// written, and a workbook without properties gets no properties parts at all, so its output does
/// not change. Dates are only written when set: the writer never stamps the current time, so the
/// same input gives the same file.
///
/// ```
/// use hypaxel::{DocumentProperties, PropertyDate};
///
/// let properties = DocumentProperties::new()
///     .title("Orders 2024")
///     .author("Finance")
///     .company("Example GmbH")
///     .created(PropertyDate::from_ymd_hms(2024, 5, 1, 12, 0, 0).unwrap())
///     .custom("Classification", "Internal")
///     .custom("Revision", 3);
/// ```
#[derive(Debug, Clone, Default, PartialEq)]
#[non_exhaustive]
pub struct DocumentProperties {
    /// `dc:title`
    pub title: Option<String>,
    /// `dc:subject`
    pub subject: Option<String>,
    /// `dc:creator`
    pub author: Option<String>,
    /// `cp:keywords`
    pub keywords: Option<String>,
    /// `dc:description`, shown as comments
    pub description: Option<String>,
    /// `cp:category`
    pub category: Option<String>,
    /// `cp:contentStatus`
    pub status: Option<String>,
    /// `cp:lastModifiedBy`
    pub last_modified_by: Option<String>,
    /// `dcterms:created`
    pub created: Option<PropertyDate>,
    /// `dcterms:modified`
    pub modified: Option<PropertyDate>,
    /// Extended property `Company`
    pub company: Option<String>,
    /// Extended property `Manager`
    pub manager: Option<String>,
    /// Extended property `Application`
    pub application: Option<String>,
    /// Custom properties in file order. Names are unique, ignoring case.
    pub custom: Vec<(String, CustomValue)>,
}

macro_rules! setters {
    ($($field:ident),*) => {
        $(
            #[doc = concat!("Sets [`", stringify!($field), "`](Self::", stringify!($field), ").")]
            pub fn $field(mut self, value: impl Into<String>) -> Self {
                self.$field = Some(value.into());
                self
            }
        )*
    };
}

/// Longest property name Excel accepts.
const MAX_NAME_CHARS: usize = 255;

impl DocumentProperties {
    pub fn new() -> Self {
        Self::default()
    }

    setters!(title, subject, author, keywords, description, category, status, last_modified_by, company, manager, application);

    /// Sets [`created`](Self::created).
    pub fn created(mut self, date: PropertyDate) -> Self {
        self.created = Some(date);
        self
    }

    /// Sets [`modified`](Self::modified).
    pub fn modified(mut self, date: PropertyDate) -> Self {
        self.modified = Some(date);
        self
    }

    /// Adds a custom property, or replaces the value of the one with this name (ignoring case).
    pub fn custom(mut self, name: impl Into<String>, value: impl Into<CustomValue>) -> Self {
        let name = name.into();
        let value = value.into();
        match self.custom.iter_mut().find(|(n, _)| n.to_lowercase() == name.to_lowercase()) {
            Some(entry) => entry.1 = value,
            None => self.custom.push((name, value)),
        }
        self
    }

    /// The value of the custom property with this name, ignoring case.
    pub fn get_custom(&self, name: &str) -> Option<&CustomValue> {
        let name = name.to_lowercase();
        self.custom.iter().find(|(n, _)| n.to_lowercase() == name).map(|(_, v)| v)
    }

    /// True if nothing is set.
    pub fn is_empty(&self) -> bool {
        !self.has_core() && !self.has_extended() && self.custom.is_empty()
    }

    fn core_text(&self) -> [(&'static [u8], &Option<String>); 8] {
        [
            (b"dc:title", &self.title),
            (b"dc:subject", &self.subject),
            (b"dc:creator", &self.author),
            (b"cp:keywords", &self.keywords),
            (b"dc:description", &self.description),
            (b"cp:lastModifiedBy", &self.last_modified_by),
            (b"cp:category", &self.category),
            (b"cp:contentStatus", &self.status),
        ]
    }

    fn extended_text(&self) -> [(&'static [u8], &Option<String>); 3] {
        [(b"Application", &self.application), (b"Manager", &self.manager), (b"Company", &self.company)]
    }

    pub(crate) fn has_core(&self) -> bool {
        self.core_text().iter().any(|(_, v)| v.is_some()) || self.created.is_some() || self.modified.is_some()
    }

    pub(crate) fn has_extended(&self) -> bool {
        self.extended_text().iter().any(|(_, v)| v.is_some())
    }

    /// Checks what the writer cannot store: text with characters XML 1.0 cannot hold, custom
    /// property names that are empty, longer than 255 characters or repeated (ignoring case), and
    /// numbers that are not finite.
    pub(crate) fn validate(&self) -> Result<()> {
        let texts = self.core_text().into_iter().chain(self.extended_text()).filter_map(|(_, v)| v.as_deref());
        for text in texts {
            check_text(text)?;
        }
        let mut seen = std::collections::HashSet::new();
        for (name, value) in &self.custom {
            if name.is_empty() || name.chars().count() > MAX_NAME_CHARS {
                return Err(Error::InvalidArgument("a custom property name must have 1 to 255 characters"));
            }
            check_text(name)?;
            if !seen.insert(name.to_lowercase()) {
                return Err(Error::InvalidArgument("custom property names must be unique, ignoring case"));
            }
            match value {
                CustomValue::Text(text) => check_text(text)?,
                CustomValue::Number(n) if !n.is_finite() => {
                    return Err(Error::InvalidArgument("a custom property number must be finite"));
                }
                _ => {}
            }
        }
        Ok(())
    }

    pub(crate) fn write_core(&self, x: &mut Vec<u8>) {
        x.extend_from_slice(xml::DECLARATION);
        x.extend_from_slice(b"<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">");
        for (name, value) in self.core_text() {
            if let Some(text) = value {
                element(x, name, text);
            }
        }
        for (name, value) in [(&b"dcterms:created"[..], &self.created), (b"dcterms:modified", &self.modified)] {
            if let Some(date) = value {
                x.push(b'<');
                x.extend_from_slice(name);
                x.extend_from_slice(b" xsi:type=\"dcterms:W3CDTF\">");
                date.write(x);
                x.extend_from_slice(b"</");
                x.extend_from_slice(name);
                x.push(b'>');
            }
        }
        x.extend_from_slice(b"</cp:coreProperties>");
    }

    pub(crate) fn write_extended(&self, x: &mut Vec<u8>) {
        x.extend_from_slice(xml::DECLARATION);
        x.extend_from_slice(b"<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">");
        for (name, value) in self.extended_text() {
            if let Some(text) = value {
                element(x, name, text);
            }
        }
        x.extend_from_slice(b"</Properties>");
    }

    pub(crate) fn write_custom(&self, x: &mut Vec<u8>) {
        x.extend_from_slice(xml::DECLARATION);
        x.extend_from_slice(b"<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">");
        for (i, (name, value)) in self.custom.iter().enumerate() {
            x.extend_from_slice(b"<property fmtid=\"{D5CDD505-2E9C-101B-9397-08002B2CF9AE}\" pid=\"");
            xml::push_int(x, i + 2);
            x.extend_from_slice(b"\" name=\"");
            escape(x, name);
            x.extend_from_slice(b"\">");
            match value {
                CustomValue::Text(text) => element(x, b"vt:lpwstr", text),
                CustomValue::Number(n) => {
                    x.extend_from_slice(b"<vt:r8>");
                    xml::push_f64(x, *n);
                    x.extend_from_slice(b"</vt:r8>");
                }
                CustomValue::Bool(b) => x.extend_from_slice(if *b { b"<vt:bool>true</vt:bool>" } else { b"<vt:bool>false</vt:bool>" }),
                CustomValue::Date(date) => {
                    x.extend_from_slice(b"<vt:filetime>");
                    date.write(x);
                    x.extend_from_slice(b"</vt:filetime>");
                }
            }
            x.extend_from_slice(b"</property>");
        }
        x.extend_from_slice(b"</Properties>");
    }
}

fn check_text(text: &str) -> Result<()> {
    let valid = |c: char| matches!(c, '\t' | '\n' | '\r') || (c >= ' ' && c != '\u{FFFE}' && c != '\u{FFFF}');
    if text.chars().all(valid) {
        Ok(())
    } else {
        Err(Error::InvalidArgument("document property text contains a control character that XML cannot hold"))
    }
}

/// Escapes XML specials only: property text is not subject to Excel's `_xHHHH_` escapes, and
/// [`DocumentProperties::validate`] has rejected the characters XML cannot hold.
fn escape(x: &mut Vec<u8>, text: &str) {
    for b in text.bytes() {
        match b {
            b'&' => x.extend_from_slice(b"&amp;"),
            b'<' => x.extend_from_slice(b"&lt;"),
            b'>' => x.extend_from_slice(b"&gt;"),
            b'"' => x.extend_from_slice(b"&quot;"),
            // As references, so that they survive in attribute values (custom property names).
            b'\t' => x.extend_from_slice(b"&#9;"),
            b'\n' => x.extend_from_slice(b"&#10;"),
            b'\r' => x.extend_from_slice(b"&#13;"),
            _ => x.push(b),
        }
    }
}

fn element(x: &mut Vec<u8>, name: &[u8], text: &str) {
    x.push(b'<');
    x.extend_from_slice(name);
    x.push(b'>');
    escape(x, text);
    x.extend_from_slice(b"</");
    x.extend_from_slice(name);
    x.push(b'>');
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dates_round_trip_through_text() {
        let date = PropertyDate::from_ymd_hms(2024, 2, 29, 23, 59, 58).unwrap();
        assert_eq!(date.to_string(), "2024-02-29T23:59:58Z");
        assert_eq!(PropertyDate::parse("2024-02-29T23:59:58Z"), Some(date));
        assert_eq!(date.unix_seconds(), 1_709_251_198);
        assert_eq!(PropertyDate::from_unix_seconds(0).unwrap().to_string(), "1970-01-01T00:00:00Z");
        assert_eq!(PropertyDate::from_ymd_hms(1, 1, 1, 0, 0, 0).unwrap().to_string(), "0001-01-01T00:00:00Z");
        assert_eq!(PropertyDate::from_ymd_hms(9999, 12, 31, 23, 59, 59).unwrap().to_string(), "9999-12-31T23:59:59Z");
    }

    #[test]
    fn parses_the_w3cdtf_forms_producers_write() {
        let noon = PropertyDate::from_ymd_hms(2024, 5, 1, 12, 0, 0).unwrap();
        assert_eq!(PropertyDate::parse("2024-05-01T12:00:00.123456789Z"), Some(noon));
        assert_eq!(PropertyDate::parse("2024-05-01T14:00:00+02:00"), Some(noon));
        assert_eq!(PropertyDate::parse("2024-05-01T07:30:00-04:30"), Some(noon));
        assert_eq!(PropertyDate::parse("2024-05-01T12:00:00"), Some(noon));
        assert_eq!(PropertyDate::parse("2024-05-01T12:00Z"), Some(noon));
        assert_eq!(PropertyDate::parse(" 2024-05-01 "), PropertyDate::from_ymd_hms(2024, 5, 1, 0, 0, 0));
        assert_eq!(PropertyDate::parse("2024-05"), PropertyDate::from_ymd_hms(2024, 5, 1, 0, 0, 0));
        assert_eq!(PropertyDate::parse("2024"), PropertyDate::from_ymd_hms(2024, 1, 1, 0, 0, 0));
        assert_eq!(PropertyDate::parse("2016-12-31T23:59:60Z"), PropertyDate::from_ymd_hms(2016, 12, 31, 23, 59, 59));
        for bad in [
            "",
            "yesterday",
            "2024-05-01T12:00:61Z",
            "2024-13-01",
            "2024-02-30",
            "2024-05-01T25:00:00Z",
            "2024-05-01T12:00:00X",
            "2024-05-01T12:00:00+2",
        ] {
            assert_eq!(PropertyDate::parse(bad), None, "{bad}");
        }
    }

    #[test]
    fn rejects_dates_outside_years_1_to_9999() {
        assert!(PropertyDate::from_unix_seconds(MAX_UNIX).is_none());
        assert!(PropertyDate::from_unix_seconds(MIN_UNIX - 1).is_none());
        assert!(PropertyDate::from_ymd_hms(10000, 1, 1, 0, 0, 0).is_none());
        assert!(PropertyDate::from_ymd_hms(2023, 2, 29, 0, 0, 0).is_none());
    }

    #[test]
    fn custom_replaces_a_name_ignoring_case() {
        let p = DocumentProperties::new().custom("Rev", 1).custom("REV", 2);
        assert_eq!(p.custom.len(), 1);
        assert_eq!(p.custom[0], ("Rev".to_string(), CustomValue::Number(2.0)));
        assert_eq!(p.get_custom("rev"), Some(&CustomValue::Number(2.0)));
    }

    #[test]
    fn validation_rejects_what_xml_cannot_hold() {
        assert!(DocumentProperties::new().title("a\u{1}b").validate().is_err());
        assert!(DocumentProperties::new().custom("", "x").validate().is_err());
        assert!(DocumentProperties::new().custom("x".repeat(256), "x").validate().is_err());
        assert!(DocumentProperties::new().custom("n", f64::NAN).validate().is_err());
        let mut repeated = DocumentProperties::new();
        repeated.custom = vec![("A".into(), CustomValue::Bool(true)), ("a".into(), CustomValue::Bool(false))];
        assert!(repeated.validate().is_err());
        assert!(DocumentProperties::new().title("tab\tand\nnew line").custom("x".repeat(255), 1.5).validate().is_ok());
    }
}
