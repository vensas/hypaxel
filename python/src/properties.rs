//! Document properties: the keyword arguments of `Writer.set_properties` and the dict that
//! `Reader.properties` returns use the same keys, so one can be passed to the other.

use hypaxel::{CustomValue, DocumentProperties, PropertyDate};
use pyo3::exceptions::{PyTypeError, PyValueError};
use pyo3::prelude::*;
use pyo3::types::{PyBool, PyDate, PyDateAccess, PyDateTime, PyDict, PyFloat, PyInt, PyString, PyTimeAccess, PyTzInfo};

/// The text properties in the order `Reader.properties` lists them.
pub(crate) const TEXT_KEYS: [&str; 11] = [
    "title",
    "subject",
    "author",
    "keywords",
    "description",
    "category",
    "status",
    "last_modified_by",
    "company",
    "manager",
    "application",
];

fn text_slot<'a>(p: &'a mut DocumentProperties, key: &str) -> &'a mut Option<String> {
    match key {
        "title" => &mut p.title,
        "subject" => &mut p.subject,
        "author" => &mut p.author,
        "keywords" => &mut p.keywords,
        "description" => &mut p.description,
        "category" => &mut p.category,
        "status" => &mut p.status,
        "last_modified_by" => &mut p.last_modified_by,
        "company" => &mut p.company,
        "manager" => &mut p.manager,
        _ => &mut p.application,
    }
}

/// A `datetime` (naive values are taken as UTC, aware ones converted to UTC) or a `date`
/// (midnight UTC), to the second.
fn to_date(value: &Bound<'_, PyAny>, what: &str) -> PyResult<PropertyDate> {
    let invalid = || PyValueError::new_err(format!("{what} is outside the years 1 to 9999"));
    if let Ok(dt) = value.cast::<PyDateTime>() {
        let utc = if dt.call_method0("utcoffset")?.is_none() {
            dt.clone()
        } else {
            let tz = PyTzInfo::utc(value.py())?;
            dt.call_method1("astimezone", (tz,))?.cast_into::<PyDateTime>()?
        };
        return PropertyDate::from_ymd_hms(
            utc.get_year(),
            utc.get_month().into(),
            utc.get_day().into(),
            utc.get_hour().into(),
            utc.get_minute().into(),
            utc.get_second().into(),
        )
        .ok_or_else(invalid);
    }
    if let Ok(d) = value.cast::<PyDate>() {
        return PropertyDate::from_ymd_hms(d.get_year(), d.get_month().into(), d.get_day().into(), 0, 0, 0).ok_or_else(invalid);
    }
    Err(PyTypeError::new_err(format!("{what} must be a datetime or a date, not {}", value.get_type().name()?)))
}

fn to_custom(name: &str, value: &Bound<'_, PyAny>) -> PyResult<CustomValue> {
    if value.is_instance_of::<PyBool>() {
        Ok(CustomValue::Bool(value.extract()?))
    } else if value.is_instance_of::<PyInt>() || value.is_instance_of::<PyFloat>() {
        Ok(CustomValue::Number(value.extract()?))
    } else if value.is_instance_of::<PyString>() {
        Ok(CustomValue::Text(value.extract()?))
    } else if value.is_instance_of::<PyDate>() {
        Ok(CustomValue::Date(to_date(value, &format!("custom property {name:?}"))?))
    } else {
        Err(PyTypeError::new_err(format!(
            "custom property {name:?} must be a str, int, float, bool, datetime or date, not {}",
            value.get_type().name()?
        )))
    }
}

/// Builds the properties from the keyword arguments of `Writer.set_properties`.
pub(crate) fn from_kwargs(kwargs: Option<&Bound<'_, PyDict>>) -> PyResult<DocumentProperties> {
    let mut p = DocumentProperties::new();
    let Some(kwargs) = kwargs else { return Ok(p) };
    for (key, value) in kwargs.iter() {
        let key: String = key.extract()?;
        if value.is_none() {
            continue;
        }
        match key.as_str() {
            k if TEXT_KEYS.contains(&k) => {
                let text = value.extract::<String>().map_err(|_| PyTypeError::new_err(format!("{k} must be a str")))?;
                *text_slot(&mut p, k) = Some(text);
            }
            "created" => p.created = Some(to_date(&value, "created")?),
            "modified" => p.modified = Some(to_date(&value, "modified")?),
            "custom" => {
                let custom = value.cast::<PyDict>().map_err(|_| PyTypeError::new_err("custom must be a dict"))?;
                for (name, value) in custom.iter() {
                    let name: String = name.extract().map_err(|_| PyTypeError::new_err("custom property names must be str"))?;
                    let value = to_custom(&name, &value)?;
                    if p.get_custom(&name).is_some() {
                        return Err(PyValueError::new_err(format!("custom property {name:?} is given twice (names ignore case)")));
                    }
                    p = p.custom(name, value);
                }
            }
            other => return Err(PyTypeError::new_err(format!("set_properties() got an unexpected keyword argument {other:?}"))),
        }
    }
    Ok(p)
}

fn date_to_py<'py>(py: Python<'py>, date: PropertyDate) -> PyResult<Bound<'py, PyDateTime>> {
    let (y, m, d, h, mi, s) = date.to_ymd_hms();
    let utc = PyTzInfo::utc(py)?;
    PyDateTime::new(py, y, m as u8, d as u8, h as u8, mi as u8, s as u8, 0, Some(&utc))
}

/// The dict `Reader.properties` returns: every key, `None` for what is not set, dates as aware
/// UTC datetimes, and `custom` as a dict in file order.
pub(crate) fn to_dict<'py>(py: Python<'py>, mut p: DocumentProperties) -> PyResult<Bound<'py, PyDict>> {
    let d = PyDict::new(py);
    for key in TEXT_KEYS {
        d.set_item(key, text_slot(&mut p, key).take())?;
    }
    d.set_item("created", p.created.map(|v| date_to_py(py, v)).transpose()?)?;
    d.set_item("modified", p.modified.map(|v| date_to_py(py, v)).transpose()?)?;
    let custom = PyDict::new(py);
    for (name, value) in p.custom {
        match value {
            CustomValue::Text(t) => custom.set_item(name, t)?,
            CustomValue::Number(n) => custom.set_item(name, n)?,
            CustomValue::Bool(b) => custom.set_item(name, b)?,
            CustomValue::Date(v) => custom.set_item(name, date_to_py(py, v)?)?,
            _ => {}
        }
    }
    d.set_item("custom", custom)?;
    Ok(d)
}
