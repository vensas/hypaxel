//! Document properties as they cross the JavaScript boundary: dates as milliseconds since the Unix
//! epoch (what `Date.getTime()` returns) and custom values tagged with their kind.

use hypaxel::{CustomValue, DocumentProperties, PropertyDate};

use crate::{Result, invalid};

/// A custom property. `kind` is `text`, `number`, `boolean` or `date`; the value is in `text`,
/// `number` (also the date, in milliseconds) or `boolean`.
#[derive(Debug, Default, Clone, PartialEq)]
#[cfg_attr(feature = "serde", derive(serde::Deserialize, serde::Serialize), serde(rename_all = "camelCase", default))]
pub struct CustomEntry {
    pub name: String,
    pub kind: String,
    pub text: Option<String>,
    pub number: Option<f64>,
    pub boolean: Option<bool>,
}

/// The document properties; `None` for what is not set.
#[derive(Debug, Default, Clone, PartialEq)]
#[cfg_attr(feature = "serde", derive(serde::Deserialize, serde::Serialize), serde(rename_all = "camelCase", default))]
pub struct PropertiesConfig {
    pub title: Option<String>,
    pub subject: Option<String>,
    pub author: Option<String>,
    pub keywords: Option<String>,
    pub description: Option<String>,
    pub category: Option<String>,
    pub status: Option<String>,
    pub last_modified_by: Option<String>,
    pub company: Option<String>,
    pub manager: Option<String>,
    pub application: Option<String>,
    /// Milliseconds since the Unix epoch.
    pub created: Option<f64>,
    /// Milliseconds since the Unix epoch.
    pub modified: Option<f64>,
    pub custom: Vec<CustomEntry>,
}

fn to_date(ms: f64, what: &str) -> Result<PropertyDate> {
    if !ms.is_finite() {
        return Err(invalid(format!("{what} is not a valid date")));
    }
    PropertyDate::from_unix_seconds((ms / 1000.0).floor() as i64).ok_or_else(|| invalid(format!("{what} is outside the years 1 to 9999")))
}

fn to_ms(date: PropertyDate) -> f64 {
    date.unix_seconds() as f64 * 1000.0
}

impl PropertiesConfig {
    pub(crate) fn into_core(self) -> Result<DocumentProperties> {
        let mut p = DocumentProperties::new();
        p.title = self.title;
        p.subject = self.subject;
        p.author = self.author;
        p.keywords = self.keywords;
        p.description = self.description;
        p.category = self.category;
        p.status = self.status;
        p.last_modified_by = self.last_modified_by;
        p.company = self.company;
        p.manager = self.manager;
        p.application = self.application;
        p.created = self.created.map(|ms| to_date(ms, "created")).transpose()?;
        p.modified = self.modified.map(|ms| to_date(ms, "modified")).transpose()?;
        for entry in self.custom {
            let what = || format!("custom property {:?}", entry.name);
            let value = match entry.kind.as_str() {
                "text" => CustomValue::Text(entry.text.ok_or_else(|| invalid(format!("{} has no text", what())))?),
                "number" => CustomValue::Number(entry.number.ok_or_else(|| invalid(format!("{} has no number", what())))?),
                "boolean" => CustomValue::Bool(entry.boolean.ok_or_else(|| invalid(format!("{} has no boolean", what())))?),
                "date" => CustomValue::Date(to_date(entry.number.ok_or_else(|| invalid(format!("{} has no date", what())))?, &what())?),
                other => return Err(invalid(format!("{} has the unknown kind {other:?}", what()))),
            };
            if p.get_custom(&entry.name).is_some() {
                return Err(invalid(format!("{} is given twice (names ignore case)", what())));
            }
            p = p.custom(entry.name, value);
        }
        Ok(p)
    }

    pub(crate) fn from_core(p: DocumentProperties) -> Self {
        let custom = p
            .custom
            .into_iter()
            .filter_map(|(name, value)| {
                let mut entry = CustomEntry { name, ..Default::default() };
                match value {
                    CustomValue::Text(t) => (entry.kind, entry.text) = ("text".into(), Some(t)),
                    CustomValue::Number(n) => (entry.kind, entry.number) = ("number".into(), Some(n)),
                    CustomValue::Bool(b) => (entry.kind, entry.boolean) = ("boolean".into(), Some(b)),
                    CustomValue::Date(d) => (entry.kind, entry.number) = ("date".into(), Some(to_ms(d))),
                    _ => return None,
                }
                Some(entry)
            })
            .collect();
        PropertiesConfig {
            title: p.title,
            subject: p.subject,
            author: p.author,
            keywords: p.keywords,
            description: p.description,
            category: p.category,
            status: p.status,
            last_modified_by: p.last_modified_by,
            company: p.company,
            manager: p.manager,
            application: p.application,
            created: p.created.map(to_ms),
            modified: p.modified.map(to_ms),
            custom,
        }
    }
}
