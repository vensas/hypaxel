package de.vensas.hypaxel.internal;

import de.vensas.hypaxel.DocumentProperties;
import java.time.Instant;
import java.util.Map;

/**
 * The document property parts of a package, {@code docProps/core.xml}, {@code app.xml} and
 * {@code custom.xml}, and their XML. Only the parts whose properties are set are written.
 */
record PropertyParts(boolean core, boolean extended, boolean custom) {
    static final PropertyParts NONE = new PropertyParts(false, false, false);

    private static final String FMTID = "{D5CDD505-2E9C-101B-9397-08002B2CF9AE}";

    static PropertyParts of(DocumentProperties p) {
        if (p == null) {
            return NONE;
        }
        boolean core = p.title() != null || p.subject() != null || p.author() != null || p.keywords() != null
                || p.description() != null || p.lastModifiedBy() != null || p.category() != null || p.status() != null
                || p.created() != null || p.modified() != null;
        boolean extended = p.application() != null || p.manager() != null || p.company() != null;
        return new PropertyParts(core, extended, !p.custom().isEmpty());
    }

    static void writeCore(XmlBuffer x, DocumentProperties p) {
        x.raw(WorkbookParts.DECLARATION);
        x.raw("<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\""
                + " xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\""
                + " xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">");
        element(x, "dc:title", p.title());
        element(x, "dc:subject", p.subject());
        element(x, "dc:creator", p.author());
        element(x, "cp:keywords", p.keywords());
        element(x, "dc:description", p.description());
        element(x, "cp:lastModifiedBy", p.lastModifiedBy());
        element(x, "cp:category", p.category());
        element(x, "cp:contentStatus", p.status());
        date(x, "dcterms:created", p.created());
        date(x, "dcterms:modified", p.modified());
        x.raw("</cp:coreProperties>");
    }

    static void writeExtended(XmlBuffer x, DocumentProperties p) {
        x.raw(WorkbookParts.DECLARATION);
        x.raw("<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\""
                + " xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">");
        element(x, "Application", p.application());
        element(x, "Manager", p.manager());
        element(x, "Company", p.company());
        x.raw("</Properties>");
    }

    static void writeCustom(XmlBuffer x, DocumentProperties p) {
        x.raw(WorkbookParts.DECLARATION);
        x.raw("<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\""
                + " xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">");
        int pid = 2;
        for (Map.Entry<String, Object> entry : p.custom().entrySet()) {
            x.raw("<property fmtid=\"").raw(FMTID).raw("\" pid=\"").putLong(pid++).raw("\" name=\"");
            x.putPropertyText(entry.getKey()).raw("\">");
            Object value = entry.getValue();
            if (value instanceof String text) {
                element(x, "vt:lpwstr", text);
            } else if (value instanceof Double number) {
                x.raw("<vt:r8>").putDouble(number).raw("</vt:r8>");
            } else if (value instanceof Boolean bool) {
                x.raw(bool ? "<vt:bool>true</vt:bool>" : "<vt:bool>false</vt:bool>");
            } else {
                date(x, "vt:filetime", (Instant) value);
            }
            x.raw("</property>");
        }
        x.raw("</Properties>");
    }

    private static void element(XmlBuffer x, String name, String text) {
        if (text != null) {
            x.raw('<').raw(name).raw('>').putPropertyText(text).raw("</").raw(name).raw('>');
        }
    }

    private static void date(XmlBuffer x, String name, Instant date) {
        if (date == null) {
            return;
        }
        x.raw('<').raw(name);
        if (name.startsWith("dcterms:")) {
            x.raw(" xsi:type=\"dcterms:W3CDTF\"");
        }
        x.raw('>').putPropertyDate(date.getEpochSecond()).raw("</").raw(name).raw('>');
    }
}
