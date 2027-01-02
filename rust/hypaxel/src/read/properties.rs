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
