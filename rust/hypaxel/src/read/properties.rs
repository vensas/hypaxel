//! Reads the document property parts (`docProps/core.xml`, `app.xml`, `custom.xml`).

use std::io::Read;

use super::xml::{Event, XmlReader};
use crate::error::{Error, Result};
use crate::properties::{CustomValue, DocumentProperties, PropertyDate};

/// Most custom properties read from one workbook.
pub(crate) const MAX_CUSTOM_PROPERTIES: usize = 10_000;
/// Most text read from the property parts together.
pub(crate) const MAX_PROPERTY_BYTES: usize = 16 * 1024 * 1024;

fn take_budget(budget: &mut usize, bytes: usize) -> Result<()> {
    *budget = budget
        .checked_sub(bytes)
        .ok_or_else(|| Error::LimitExceeded(format!("the document properties hold more than {MAX_PROPERTY_BYTES} bytes of text")))?;
    Ok(())
}

/// Reads the children of the root element: `visit` gets each child's local name and returns the
/// field its text goes to, or `None` to skip the child.
fn read_children<S: Read>(
    xml: &mut XmlReader<S>,
    props: &mut DocumentProperties,
    budget: &mut usize,
    mut visit: impl FnMut(&[u8], &mut DocumentProperties, String),
    wanted: &[&[u8]],
) -> Result<()> {
    let mut depth = 0usize;
    loop {
        match xml.next()? {
            Event::Start(tag) => {
                depth += 1;
                if depth == 1 {
                    continue;
                }
                let name = tag.name;
                if depth == 2 && wanted.contains(&name) {
                    let name = name.to_vec();
                    let mut text = String::new();
                    xml.read_text_into(&mut text, false)?;
                    take_budget(budget, text.len())?;
                    // LibreOffice writes empty elements for fields that are not set.
                    if !text.trim().is_empty() {
                        visit(&name, props, text);
                    }
                } else {
                    xml.skip_element()?;
                }
                depth -= 1;
            }
            Event::End(_) => depth = depth.saturating_sub(1),
            Event::Eof => return Ok(()),
            _ => {}
        }
    }
}

pub(crate) fn parse_core<S: Read>(xml: &mut XmlReader<S>, props: &mut DocumentProperties, budget: &mut usize) -> Result<()> {
    const WANTED: &[&[u8]] = &[
        b"title",
        b"subject",
        b"creator",
        b"keywords",
        b"description",
        b"lastModifiedBy",
        b"category",
        b"contentStatus",
        b"created",
        b"modified",
    ];
    read_children(
        xml,
        props,
        budget,
        |name, p, text| {
            let slot = match name {
                b"title" => &mut p.title,
                b"subject" => &mut p.subject,
                b"creator" => &mut p.author,
                b"keywords" => &mut p.keywords,
                b"description" => &mut p.description,
                b"lastModifiedBy" => &mut p.last_modified_by,
                b"category" => &mut p.category,
                b"contentStatus" => &mut p.status,
                b"created" => {
                    p.created = PropertyDate::parse(&text);
                    return;
                }
                b"modified" => {
                    p.modified = PropertyDate::parse(&text);
                    return;
                }
                _ => return,
            };
            *slot = Some(text);
        },
        WANTED,
    )
}

pub(crate) fn parse_extended<S: Read>(xml: &mut XmlReader<S>, props: &mut DocumentProperties, budget: &mut usize) -> Result<()> {
    read_children(
        xml,
        props,
        budget,
        |name, p, text| match name {
            b"Company" => p.company = Some(text),
            b"Manager" => p.manager = Some(text),
            b"Application" => p.application = Some(text),
            _ => {}
        },
        &[b"Company", b"Manager", b"Application"],
    )
}

pub(crate) fn parse_custom<S: Read>(xml: &mut XmlReader<S>, props: &mut DocumentProperties, budget: &mut usize) -> Result<()> {
    let mut depth = 0usize;
    loop {
        let tag = match xml.next()? {
            Event::Start(tag) => tag,
            Event::End(_) => {
                depth = depth.saturating_sub(1);
                continue;
            }
            Event::Eof => return Ok(()),
            _ => continue,
        };
        depth += 1;
        if depth == 1 {
            continue;
        }
        if depth != 2 || tag.name != b"property" {
            xml.skip_element()?;
            depth -= 1;
            continue;
        }
        let mut name = String::new();
        if let Some(raw) = tag.attr(b"name") {
            super::xml::decode_into(&mut name, raw, true, false).map_err(|m| xml.malformed(m))?;
        }
        // The value is the property's one child element.
        let mut value = None;
        loop {
            match xml.next()? {
                Event::Start(child) => {
                    let kind = child.name.to_vec();
                    let mut text = String::new();
                    xml.read_text_into(&mut text, false)?;
                    take_budget(budget, text.len() + name.len())?;
                    if value.is_none() {
                        value = convert(&kind, text);
                    }
                }
                Event::Empty(child) => {
                    // A self-closing value such as `<vt:lpwstr/>` is empty.
                    if value.is_none() {
                        value = convert(child.name, String::new());
                    }
                }
                Event::End(_) => break,
                Event::Eof => return Err(xml.malformed("a property element is not closed")),
                _ => {}
            }
        }
        depth -= 1;
        let (Some(value), false) = (value, name.is_empty()) else { continue };
        let key = name.to_lowercase();
        if let Some(entry) = props.custom.iter_mut().find(|(n, _)| n.to_lowercase() == key) {
            entry.1 = value;
        } else {
            if props.custom.len() >= MAX_CUSTOM_PROPERTIES {
                return Err(Error::LimitExceeded(format!("the workbook has more than {MAX_CUSTOM_PROPERTIES} custom properties")));
            }
            props.custom.push((name, value));
        }
    }
}

/// Converts a `vt:` value. Types without a counterpart (vectors, blobs, currency, errors) give
/// `None`, and the property is left out.
fn convert(kind: &[u8], text: String) -> Option<CustomValue> {
    match kind {
        b"lpwstr" | b"lpstr" | b"bstr" => Some(CustomValue::Text(text)),
        b"i1" | b"i2" | b"i4" | b"i8" | b"int" | b"ui1" | b"ui2" | b"ui4" | b"ui8" | b"uint" | b"r4" | b"r8" | b"decimal" => {
            text.trim().parse::<f64>().ok().filter(|n| n.is_finite()).map(CustomValue::Number)
        }
        b"bool" => match text.trim() {
            "true" | "1" => Some(CustomValue::Bool(true)),
            "false" | "0" => Some(CustomValue::Bool(false)),
            _ => None,
        },
        b"filetime" | b"date" => Some(match PropertyDate::parse(&text) {
            Some(date) => CustomValue::Date(date),
            None => CustomValue::Text(text),
        }),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn custom(xml: &str) -> Result<Vec<(String, CustomValue)>> {
        let mut props = DocumentProperties::default();
        let mut budget = MAX_PROPERTY_BYTES;
        parse_custom(&mut XmlReader::new(xml.as_bytes(), "docProps/custom.xml"), &mut props, &mut budget)?;
        Ok(props.custom)
    }

    #[test]
    fn reads_every_custom_value_type() {
        let xml = r#"<Properties xmlns:vt="v">
            <property name="s"><vt:lpstr>a</vt:lpstr></property>
            <property name="b"><vt:bstr>b</vt:bstr></property>
            <property name="empty"><vt:lpwstr/></property>
            <property name="i"><vt:i4> 42 </vt:i4></property>
            <property name="u"><vt:ui8>7</vt:ui8></property>
            <property name="d"><vt:decimal>1.25</vt:decimal></property>
            <property name="t"><vt:bool>1</vt:bool></property>
            <property name="f"><vt:bool>false</vt:bool></property>
            <property name="when"><vt:filetime>2024-05-01T12:00:00Z</vt:filetime></property>
            <property name="bad date"><vt:date>soon</vt:date></property>
            <property name="vector"><vt:vector size="1" baseType="lpstr"><vt:lpstr>x</vt:lpstr></vt:vector></property>
            <property name="blob"><vt:blob>AAAA</vt:blob></property>
            <property name="nan"><vt:r8>NaN</vt:r8></property>
            <property name="yes?"><vt:bool>maybe</vt:bool></property>
            <property><vt:lpwstr>no name</vt:lpwstr></property>
            <property name="S"><vt:lpwstr>replaces s</vt:lpwstr></property>
        </Properties>"#;
        let text = |s: &str| CustomValue::Text(s.into());
        assert_eq!(
            custom(xml).unwrap(),
            [
                ("s".into(), text("replaces s")),
                ("b".into(), text("b")),
                ("empty".into(), text("")),
                ("i".into(), CustomValue::Number(42.0)),
                ("u".into(), CustomValue::Number(7.0)),
                ("d".into(), CustomValue::Number(1.25)),
                ("t".into(), CustomValue::Bool(true)),
                ("f".into(), CustomValue::Bool(false)),
                ("when".into(), CustomValue::Date(PropertyDate::from_ymd_hms(2024, 5, 1, 12, 0, 0).unwrap())),
                ("bad date".into(), text("soon")),
            ]
        );
    }

    #[test]
    fn rejects_unclosed_properties_and_bounds_the_count() {
        assert!(matches!(custom(r#"<Properties><property name="a"><vt:lpwstr>x</vt:lpwstr>"#), Err(Error::Malformed { .. })));
        let many: String =
            (0..=MAX_CUSTOM_PROPERTIES).map(|i| format!(r#"<property name="p{i}"><vt:bool>1</vt:bool></property>"#)).collect();
        assert!(matches!(custom(&format!("<Properties>{many}</Properties>")), Err(Error::LimitExceeded(_))));
    }

    #[test]
    fn reads_only_direct_children_of_extended_properties() {
        let xml =
            "<Properties><HeadingPairs><Company>nested</Company></HeadingPairs><Company>Example</Company><Manager> </Manager></Properties>";
        let mut props = DocumentProperties::default();
        parse_extended(&mut XmlReader::new(xml.as_bytes(), "docProps/app.xml"), &mut props, &mut MAX_PROPERTY_BYTES.clone()).unwrap();
        assert_eq!((props.company.as_deref(), props.manager), (Some("Example"), None));
    }
}
