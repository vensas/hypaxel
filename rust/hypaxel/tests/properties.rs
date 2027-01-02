use std::io::Cursor;

use hypaxel::*;

fn write(properties: Option<&DocumentProperties>) -> Vec<u8> {
    let mut writer = XlsxWriter::new(Vec::new());
    if let Some(p) = properties {
        writer.set_properties(p).unwrap();
    }
    let mut sheet = writer.add_worksheet("Data").unwrap();
    sheet.add_row(("a", 1)).unwrap();
    writer.finish().unwrap()
}

fn read(bytes: &[u8]) -> DocumentProperties {
    XlsxReader::new(Cursor::new(bytes)).unwrap().properties().unwrap()
}

fn testdata(name: &str) -> String {
    format!("{}/../../testdata/reader/{name}", env!("CARGO_MANIFEST_DIR"))
}

fn date(y: i32, m: u32, d: u32, h: u32, mi: u32, s: u32) -> PropertyDate {
    PropertyDate::from_ymd_hms(y, m, d, h, mi, s).unwrap()
}

fn full() -> DocumentProperties {
    DocumentProperties::new()
        .title("Quarterly <orders> & \"more\"")
        .subject("Subject")
        .author("Author")
        .keywords("a; b")
        .description("  line one\nline two\r\n")
        .category("Category")
        .status("Final")
        .last_modified_by("Editor")
        .company("Company")
        .manager("Manager")
        .application("Report service")
        .created(date(2024, 5, 1, 12, 0, 0))
        .modified(date(2024, 5, 2, 8, 30, 15))
        .custom("Text", "value _x0041_ \u{1F600}")
        .custom("Number", -1.5e-7)
        .custom("Integer", 42)
        .custom("Yes", true)
        .custom("No", false)
        .custom("When", date(1900, 1, 1, 0, 0, 0))
        .custom("Name with \"quotes\" & <brackets>\tand tab", "x")
}

fn part_names(bytes: &[u8]) -> Vec<String> {
    // The local file headers: signature, then the name length at offset 26 and the name at 30.
    let mut names = Vec::new();
    let mut i = 0;
    while let Some(at) = bytes[i..].windows(4).position(|w| w == b"PK\x03\x04") {
        let start = i + at;
        let len = u16::from_le_bytes([bytes[start + 26], bytes[start + 27]]) as usize;
        names.push(String::from_utf8_lossy(&bytes[start + 30..start + 30 + len]).into_owned());
        i = start + 30 + len;
    }
    names
}

#[test]
fn output_without_properties_is_unchanged() {
    let plain = write(None);
    assert_eq!(write(Some(&DocumentProperties::new())), plain);
    assert!(part_names(&plain).iter().all(|n| !n.starts_with("docProps/")), "{:?}", part_names(&plain));
    assert_eq!(read(&plain), DocumentProperties::default());
}

#[test]
fn properties_round_trip() {
    let bytes = write(Some(&full()));
    let names = part_names(&bytes);
    for part in ["docProps/core.xml", "docProps/app.xml", "docProps/custom.xml"] {
        assert!(names.iter().any(|n| n == part), "{part} missing from {names:?}");
    }
    let read = read(&bytes);
    let mut expected = full();
    // Integers are written and read as numbers.
    expected.custom[2].1 = CustomValue::Number(42.0);
    assert_eq!(read, expected);
    assert_eq!(read.get_custom("yes"), Some(&CustomValue::Bool(true)));
}

#[test]
fn only_the_parts_in_use_are_written() {
    let core = write(Some(&DocumentProperties::new().title("t")));
    let names = part_names(&core);
    assert!(names.contains(&"docProps/core.xml".to_string()));
    assert!(!names.iter().any(|n| n == "docProps/app.xml" || n == "docProps/custom.xml"));

    let custom = write(Some(&DocumentProperties::new().custom("k", "v")));
    let names = part_names(&custom);
    assert!(names.contains(&"docProps/custom.xml".to_string()));
    assert!(!names.iter().any(|n| n == "docProps/core.xml" || n == "docProps/app.xml"));
    assert_eq!(read(&custom).get_custom("K"), Some(&CustomValue::Text("v".into())));
}

#[test]
fn the_same_properties_give_the_same_bytes() {
    let p = full();
    assert_eq!(write(Some(&p)), write(Some(&p)));
    let later = p.clone().created(date(2024, 5, 1, 12, 0, 1));
    assert_ne!(write(Some(&p)), write(Some(&later)));
}

#[test]
fn a_later_call_replaces_the_properties() {
    let mut writer = XlsxWriter::new(Vec::new());
    writer.set_properties(&DocumentProperties::new().title("first")).unwrap();
    writer.set_properties(&DocumentProperties::new().author("second")).unwrap();
    let props = read(&writer.finish().unwrap());
    assert_eq!((props.title, props.author.as_deref()), (None, Some("second")));
}

#[test]
fn invalid_properties_are_rejected_when_set() {
    let mut writer = XlsxWriter::new(Vec::new());
    for bad in [
        DocumentProperties::new().title("bell\u{7}"),
        DocumentProperties::new().custom("", 1),
        DocumentProperties::new().custom("n", f64::INFINITY),
    ] {
        assert!(matches!(writer.set_properties(&bad), Err(Error::InvalidArgument(_))), "{bad:?}");
    }
    writer.finish().unwrap();
}

#[test]
fn reads_properties_saved_by_libreoffice() {
    // Written by Hypaxel with `full`-like properties, then converted by LibreOffice, which reorders
    // the custom properties by name, writes booleans as 1 and splits keywords at semicolons.
    let props = XlsxReader::open(testdata("libreoffice-properties.xlsx")).unwrap().properties().unwrap();
    assert_eq!(props.title.as_deref(), Some("Quarterly orders"));
    assert_eq!(props.subject.as_deref(), Some("Order export"));
    assert_eq!(props.author.as_deref(), Some("Reporting service"));
    assert_eq!(props.keywords.as_deref(), Some("orders export"));
    assert_eq!(props.description.as_deref(), Some("Generated test workbook"));
    assert_eq!(props.category.as_deref(), Some("Reports"));
    assert_eq!(props.status.as_deref(), Some("Draft"));
    assert_eq!(props.last_modified_by, None, "an empty element reads as not set");
    assert_eq!(props.company.as_deref(), Some("Example Corp"));
    assert_eq!(props.manager.as_deref(), Some("Operations"));
    assert!(props.application.as_deref().is_some_and(|a| a.starts_with("LibreOffice/")));
    assert_eq!(props.created, Some(date(2026, 3, 14, 9, 26, 53)));
    assert_eq!(props.modified, Some(date(2026, 3, 15, 17, 0, 0)));
    assert_eq!(
        props.custom,
        [
            ("Approved".to_string(), CustomValue::Bool(true)),
            ("Department".to_string(), CustomValue::Text("Sales".into())),
            ("Due".to_string(), CustomValue::Date(date(2026, 4, 1, 0, 0, 0))),
            ("Ratio".to_string(), CustomValue::Number(0.25)),
            ("Revision".to_string(), CustomValue::Number(7.0)),
        ]
    );
}

#[test]
fn reads_properties_saved_by_excel_and_others() {
    let props = XlsxReader::open(testdata("excel.xlsx")).unwrap().properties().unwrap();
    assert_eq!(props.application.as_deref(), Some("Microsoft Macintosh Excel"));
    assert_eq!(props.created, Some(date(2026, 11, 21, 19, 7, 28)));
    assert_eq!(props.modified, Some(date(2026, 11, 21, 19, 7, 28)));
    assert_eq!(props.author, None);
    assert!(props.custom.is_empty());

    // LibreOffice writes empty elements for fields that are not set.
    let props = XlsxReader::open(testdata("libreoffice.xlsx")).unwrap().properties().unwrap();
    assert_eq!((props.title, props.author, props.last_modified_by), (None, None, None));

    // Google Sheets writes no property parts at all.
    assert_eq!(XlsxReader::open(testdata("google-sheets.xlsx")).unwrap().properties().unwrap(), DocumentProperties::default());
    for file in ["numbers.xlsx", "excel-merges.xlsx", "libreoffice-merges.xlsx", "excel-totals.xlsx"] {
        XlsxReader::open(testdata(file)).unwrap().properties().unwrap();
    }
}

#[test]
fn rows_still_read_after_properties() {
    let bytes = write(Some(&full()));
    let mut reader = XlsxReader::new(Cursor::new(&bytes[..])).unwrap();
    reader.properties().unwrap();
    let mut rows = reader.worksheet_at(0).unwrap();
    assert!(rows.next_row().unwrap().is_some());
}

#[cfg(feature = "chrono")]
#[test]
fn dates_convert_from_and_to_chrono() {
    use chrono::{DateTime, FixedOffset, Utc};
    let local = DateTime::<FixedOffset>::parse_from_rfc3339("2024-05-01T14:00:00.750+02:00").unwrap();
    let date = PropertyDate::try_from(local).unwrap();
    assert_eq!(date.to_string(), "2024-05-01T12:00:00Z");
    assert_eq!(DateTime::<Utc>::from(date).to_rfc3339(), "2024-05-01T12:00:00+00:00");
}
