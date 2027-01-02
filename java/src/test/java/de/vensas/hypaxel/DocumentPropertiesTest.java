package de.vensas.hypaxel;

import static de.vensas.hypaxel.ReaderTest.pkg;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.poi.ooxml.POIXMLProperties;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Writing document properties with {@link XlsxWriter#setProperties} and reading them with {@link XlsxReader#properties()}. */
class DocumentPropertiesTest {
    private static final String ROOT_RELS_OPEN = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>";
    private static final String WORKBOOK = "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
            + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets><sheet name=\"S\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>";
    private static final String WORKBOOK_RELS = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
            + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/></Relationships>";
    private static final String SHEET = "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>"
            + "<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>a</t></is></c></row></sheetData></worksheet>";
    private static final String CUSTOM_OPEN = "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\" "
            + "xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">";

    private static byte[] write(DocumentProperties properties) {
        return Xlsx.write(writer -> {
            if (properties != null) {
                writer.setProperties(properties);
            }
            writer.addWorksheet("Data").addRow("a", 1);
        });
    }

    private static DocumentProperties read(byte[] xlsx) throws IOException {
        try (XlsxReader reader = XlsxReader.open(xlsx)) {
            return reader.properties();
        }
    }

    private static DocumentProperties testdata(String file) throws IOException {
        try (XlsxReader reader = XlsxReader.open(Path.of("..", "testdata", "reader", file))) {
            return reader.properties();
        }
    }

    private static Instant date(String text) {
        return Instant.parse(text);
    }

    private static DocumentProperties full() {
        return DocumentProperties.builder()
                .title("Quarterly <orders> & \"more\"")
                .subject("Subject")
                .author("Author")
                .keywords("a; b")
                .description("  line one\nline two\r\n")
                .category("Category")
                .status("Final")
                .lastModifiedBy("Editor")
                .company("Company")
                .manager("Manager")
                .application("Report service")
                .created(date("2024-05-01T12:00:00Z"))
                .modified(date("2024-05-02T08:30:15Z"))
                .custom("Text", "value _x0041_ \uD83D\uDE00")
                .custom("Number", -1.5e-7)
                .custom("Integer", 42)
                .custom("Yes", true)
                .custom("No", false)
                .custom("When", date("1900-01-01T00:00:00Z"))
                .custom("Name with \"quotes\" & <brackets>\tand tab", "x")
                .build();
    }

    /** A package with one sheet and the given root relationships (after the workbook's) and extra parts. */
    private static byte[] withParts(String rootRels, String... parts) {
        List<String> all = new ArrayList<>(List.of("_rels/.rels", ROOT_RELS_OPEN + rootRels + "</Relationships>", "xl/workbook.xml", WORKBOOK,
                "xl/_rels/workbook.xml.rels", WORKBOOK_RELS, "xl/worksheets/sheet1.xml", SHEET));
        all.addAll(List.of(parts));
        return pkg(all.toArray(String[]::new));
    }

    private static byte[] withCustom(String properties) {
        return withParts("", "docProps/custom.xml", CUSTOM_OPEN + properties + "</Properties>");
    }

    private static String property(String name, String value) {
        return "<property fmtid=\"{D5CDD505-2E9C-101B-9397-08002B2CF9AE}\" pid=\"2\" name=\"" + name + "\">" + value + "</property>";
    }

    @Test
    void outputWithoutPropertiesIsUnchanged() throws IOException {
        byte[] plain = write(null);
        assertArrayEquals(plain, write(DocumentProperties.EMPTY));
        assertArrayEquals(plain, write(DocumentProperties.builder().title("t").title(null).build()));
        Set<String> names = Xlsx.parts(plain).keySet();
        assertTrue(names.stream().noneMatch(n -> n.startsWith("docProps/")), names.toString());
        assertEquals(DocumentProperties.EMPTY, read(plain));
        assertTrue(read(plain).isEmpty());
    }

    @Test
    void propertiesRoundTrip() throws IOException {
        byte[] xlsx = write(full());
        Set<String> names = Xlsx.parts(xlsx).keySet();
        for (String part : List.of("docProps/core.xml", "docProps/app.xml", "docProps/custom.xml")) {
            assertTrue(names.contains(part), part + " missing from " + names);
        }
        DocumentProperties read = read(xlsx);
        assertEquals(full(), read);
        assertEquals(full().hashCode(), read.hashCode());
        assertEquals(42.0, read.custom().get("Integer"), "integers are written and read as numbers");
        assertEquals(Boolean.TRUE, read.custom("yes"));
        assertNull(read.custom("missing"));
        assertEquals("  line one\nline two\r\n", read.description());
        assertEquals(List.of("Text", "Number", "Integer", "Yes", "No", "When", "Name with \"quotes\" & <brackets>\tand tab"),
                new ArrayList<>(read.custom().keySet()));
    }

    @Test
    void writesTheSameXmlAsTheOtherImplementations() {
        byte[] xlsx = write(DocumentProperties.builder()
                .title("T & <x>")
                .author("A\tB")
                .created(date("0001-01-01T00:00:00Z"))
                .modified(Instant.parse("2024-05-02T08:30:15.999Z"))
                .company("C")
                .custom("n\"", 1.5)
                .custom("i", 3)
                .custom("b", false)
                .custom("d", date("9999-12-31T23:59:59Z"))
                .custom("s", "v\r")
                .build());
        String declaration = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
        assertEquals(declaration + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" "
                + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\"><dc:title>T &amp; &lt;x&gt;</dc:title><dc:creator>A&#9;B</dc:creator>"
                + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">0001-01-01T00:00:00Z</dcterms:created>"
                + "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">2024-05-02T08:30:15Z</dcterms:modified></cp:coreProperties>",
                Xlsx.part(xlsx, "docProps/core.xml"));
        assertEquals(declaration + "<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\" "
                + "xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\"><Company>C</Company></Properties>",
                Xlsx.part(xlsx, "docProps/app.xml"));
        String fmtid = "<property fmtid=\"{D5CDD505-2E9C-101B-9397-08002B2CF9AE}\" pid=\"";
        assertEquals(declaration + CUSTOM_OPEN
                + fmtid + "2\" name=\"n&quot;\"><vt:r8>1.5</vt:r8></property>"
                + fmtid + "3\" name=\"i\"><vt:r8>3</vt:r8></property>"
                + fmtid + "4\" name=\"b\"><vt:bool>false</vt:bool></property>"
                + fmtid + "5\" name=\"d\"><vt:filetime>9999-12-31T23:59:59Z</vt:filetime></property>"
                + fmtid + "6\" name=\"s\"><vt:lpwstr>v&#13;</vt:lpwstr></property></Properties>",
                Xlsx.part(xlsx, "docProps/custom.xml"));
        assertEquals(declaration + ROOT_RELS_OPEN
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties\" Target=\"docProps/app.xml\"/>"
                + "<Relationship Id=\"rId4\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/custom-properties\" Target=\"docProps/custom.xml\"/>"
                + "</Relationships>", Xlsx.part(xlsx, "_rels/.rels"));
        assertTrue(Xlsx.part(xlsx, "[Content_Types].xml").endsWith(
                "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>"
                + "<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>"
                + "<Override PartName=\"/docProps/custom.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.custom-properties+xml\"/>"
                + "</Types>"));
        List<String> order = new ArrayList<>(Xlsx.parts(xlsx).keySet());
        assertEquals(List.of("xl/_rels/workbook.xml.rels", "docProps/core.xml", "docProps/app.xml", "docProps/custom.xml", "[Content_Types].xml",
                "_rels/.rels"), order.subList(order.size() - 6, order.size()));
    }

    @Test
    void onlyThePartsInUseAreWritten() throws IOException {
        Map<String, String> core = Xlsx.parts(write(DocumentProperties.builder().title("t").build()));
        assertTrue(core.containsKey("docProps/core.xml"));
        assertFalse(core.containsKey("docProps/app.xml") || core.containsKey("docProps/custom.xml"));
        assertFalse(core.get("[Content_Types].xml").contains("docProps/app.xml"));

        byte[] custom = write(DocumentProperties.builder().custom("k", "v").build());
        Map<String, String> parts = Xlsx.parts(custom);
        assertTrue(parts.containsKey("docProps/custom.xml"));
        assertFalse(parts.containsKey("docProps/core.xml") || parts.containsKey("docProps/app.xml"));
        assertTrue(parts.get("_rels/.rels").contains("<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/custom-properties\""));
        assertEquals("v", read(custom).custom("K"));

        Map<String, String> extended = Xlsx.parts(write(DocumentProperties.builder().manager("m").build()));
        assertEquals(Set.of("docProps/app.xml"), Set.of(extended.keySet().stream().filter(n -> n.startsWith("docProps/")).toArray(String[]::new)));
    }

    @Test
    void theSamePropertiesGiveTheSameBytes() {
        DocumentProperties p = full();
        assertArrayEquals(write(p), write(p));
        DocumentProperties later = p.toBuilder().created(date("2024-05-01T12:00:01Z")).build();
        assertNotEquals(p, later);
        assertFalse(java.util.Arrays.equals(write(p), write(later)));
    }

    @Test
    void aLaterCallReplacesTheProperties() throws IOException {
        byte[] xlsx = Xlsx.write(writer -> {
            writer.setProperties(DocumentProperties.builder().title("first").build());
            writer.addWorksheet("Data").addRow("a");
            writer.setProperties(DocumentProperties.builder().author("second").build());
        });
        DocumentProperties props = read(xlsx);
        assertNull(props.title());
        assertEquals("second", props.author());
    }

    @Test
    void invalidPropertiesAreRejectedWhenSet() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (XlsxWriter writer = XlsxWriter.create(out)) {
            for (DocumentProperties bad : List.of(
                    DocumentProperties.builder().title("bell\u0007").build(),
                    DocumentProperties.builder().company("\uFFFE").build(),
                    DocumentProperties.builder().custom("", 1).build(),
                    DocumentProperties.builder().custom("x".repeat(256), "x").build(),
                    DocumentProperties.builder().custom("n", Double.POSITIVE_INFINITY).build(),
                    DocumentProperties.builder().custom("n", Double.NaN).build(),
                    DocumentProperties.builder().custom("s", "nul\u0000").build(),
                    DocumentProperties.builder().custom("name\u0001", "x").build(),
                    DocumentProperties.builder().created(date("+10000-01-01T00:00:00Z")).build(),
                    DocumentProperties.builder().modified(date("0000-12-31T23:59:59Z")).build(),
                    DocumentProperties.builder().custom("d", date("-0001-01-01T00:00:00Z")).build())) {
                XlsxException e = assertThrows(XlsxException.class, () -> writer.setProperties(bad), bad.toString());
                assertEquals(XlsxException.Kind.INVALID_ARGUMENT, e.kind());
            }
            writer.setProperties(DocumentProperties.builder().title("tab\tand\nnew line").custom("x".repeat(255), 1.5).build());
            assertThrows(NullPointerException.class, () -> writer.setProperties(null));
            writer.finish();
            XlsxException e = assertThrows(XlsxException.class, () -> writer.setProperties(DocumentProperties.EMPTY));
            assertEquals(XlsxException.Kind.INVALID_STATE, e.kind());
        }
        assertEquals("tab\tand\nnew line", read(out.toByteArray()).title());
    }

    @Test
    void builderReplacesAndRemovesCustomPropertiesIgnoringCase() {
        DocumentProperties p = DocumentProperties.builder().custom("Rev", 1).custom("REV", 2).custom("Other", "x").build();
        assertEquals(Map.of("Rev", 2.0, "Other", "x"), p.custom());
        assertEquals(2.0, p.custom("rev"));
        assertEquals(Map.of("Other", "x"), p.toBuilder().removeCustom("rEv").removeCustom("none").build().custom());
        assertThrows(UnsupportedOperationException.class, () -> p.custom().put("a", "b"));
        assertEquals(date("2024-05-01T12:00:00Z"), DocumentProperties.builder().created(Instant.parse("2024-05-01T12:00:00.750Z")).build().created());
        assertEquals("DocumentProperties[title=T, created=2024-05-01T12:00:00Z, custom={Rev=2.0}]",
                DocumentProperties.builder().title("T").created(date("2024-05-01T12:00:00Z")).custom("Rev", 2).build().toString());
        assertEquals("DocumentProperties[]", DocumentProperties.EMPTY.toString());
        assertNotEquals(DocumentProperties.EMPTY, "not properties");
        assertNotEquals(DocumentProperties.builder().custom("a", 1).custom("b", 2).build(),
                DocumentProperties.builder().custom("b", 2).custom("a", 1).build(), "custom properties keep their order");
        assertFalse(DocumentProperties.builder().custom("k", true).build().isEmpty());
        assertFalse(DocumentProperties.builder().application("x").build().isEmpty());
        assertFalse(DocumentProperties.builder().modified(Instant.EPOCH).build().isEmpty());
        assertEquals(full(), full().toBuilder().build());
    }

    @Test
    void poiReadsThePropertiesBack() throws IOException {
        try (XSSFWorkbook workbook = Xlsx.read(write(full()))) {
            POIXMLProperties properties = workbook.getProperties();
            POIXMLProperties.CoreProperties core = properties.getCoreProperties();
            assertEquals("Quarterly <orders> & \"more\"", core.getTitle());
            assertEquals("Subject", core.getSubject());
            assertEquals("Author", core.getCreator());
            assertEquals("a; b", core.getKeywords());
            assertEquals("Category", core.getCategory());
            assertEquals("Final", core.getContentStatus());
            assertEquals("Editor", core.getLastModifiedByUser());
            assertEquals(Date.from(date("2024-05-01T12:00:00Z")), core.getCreated());
            assertEquals(Date.from(date("2024-05-02T08:30:15Z")), core.getModified());
            POIXMLProperties.ExtendedProperties extended = properties.getExtendedProperties();
            assertEquals("Company", extended.getCompany());
            assertEquals("Manager", extended.getManager());
            assertEquals("Report service", extended.getApplication());
            POIXMLProperties.CustomProperties custom = properties.getCustomProperties();
            assertEquals("value _x0041_ \uD83D\uDE00", custom.getProperty("Text").getLpwstr());
            assertEquals(42.0, custom.getProperty("Integer").getR8());
            assertTrue(custom.getProperty("Yes").getBool());
            assertNotNull(custom.getProperty("When").getFiletime());
            assertTrue(custom.contains("Name with \"quotes\" & <brackets>\tand tab"));
        }
    }

    @Test
    void readsPropertiesSavedByLibreOffice() throws IOException {
        // Written by Hypaxel, then converted by LibreOffice, which reorders the custom properties by
        // name, writes booleans as 1 and splits keywords at semicolons.
        DocumentProperties props = testdata("libreoffice-properties.xlsx");
        assertEquals("Quarterly orders", props.title());
        assertEquals("Order export", props.subject());
        assertEquals("Reporting service", props.author());
        assertEquals("orders export", props.keywords());
        assertEquals("Generated test workbook", props.description());
        assertEquals("Reports", props.category());
        assertEquals("Draft", props.status());
        assertNull(props.lastModifiedBy(), "an empty element reads as not set");
        assertEquals("Example Corp", props.company());
        assertEquals("Operations", props.manager());
        assertTrue(props.application().startsWith("LibreOffice/"), props.application());
        assertEquals(date("2026-03-14T09:26:53Z"), props.created());
        assertEquals(date("2026-03-15T17:00:00Z"), props.modified());
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("Approved", true);
        expected.put("Department", "Sales");
        expected.put("Due", date("2026-04-01T00:00:00Z"));
        expected.put("Ratio", 0.25);
        expected.put("Revision", 7.0);
        assertEquals(new ArrayList<>(expected.entrySet()), new ArrayList<>(props.custom().entrySet()));
    }

    @Test
    void readsPropertiesSavedByExcelAndOthers() throws IOException {
        DocumentProperties excel = testdata("excel.xlsx");
        assertEquals("Microsoft Macintosh Excel", excel.application());
        assertEquals(date("2026-11-21T19:07:28Z"), excel.created());
        assertEquals(date("2026-11-21T19:07:28Z"), excel.modified());
        assertNull(excel.author());
        assertTrue(excel.custom().isEmpty());

        // LibreOffice writes empty elements for fields that are not set.
        DocumentProperties libreOffice = testdata("libreoffice.xlsx");
        assertNull(libreOffice.title());
        assertNull(libreOffice.author());
        assertNull(libreOffice.lastModifiedBy());

        // Google Sheets writes no property parts at all.
        assertEquals(DocumentProperties.EMPTY, testdata("google-sheets.xlsx"));
        for (String file : List.of("numbers.xlsx", "excel-merges.xlsx", "libreoffice-merges.xlsx", "excel-totals.xlsx")) {
            assertNotNull(testdata(file));
        }
    }

    @Test
    void rowsStillReadAfterProperties() throws IOException {
        try (XlsxReader reader = XlsxReader.open(write(full()))) {
            assertEquals("Quarterly <orders> & \"more\"", reader.properties().title());
            try (SheetReader rows = reader.worksheet(0)) {
                Row row = rows.nextRow();
                assertEquals("a", row.getString(1));
                assertEquals(1.0, row.getNumber(2));
            }
            assertEquals(reader.properties(), reader.properties(), "the parts are read on each call");
        }
    }

    @Test
    void closedReaderRejectsReadingProperties() throws IOException {
        XlsxReader reader = XlsxReader.open(write(full()));
        reader.close();
        assertEquals(XlsxException.Kind.INVALID_STATE, assertThrows(XlsxException.class, reader::properties).kind());
    }

    @Test
    void followsTheRootRelationshipsIncludingStrict() throws IOException {
        String core = "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>moved</dc:title></cp:coreProperties>";
        String app = "<Properties xmlns=\"http://purl.oclc.org/ooxml/officeDocument/extendedProperties\"><Company>strict</Company>"
                + "<HeadingPairs><vt:vector xmlns:vt=\"v\"><Company>nested</Company></vt:vector></HeadingPairs></Properties>";
        String custom = "<Properties xmlns=\"c\">" + property("Strict", "<vt:lpwstr>yes</vt:lpwstr>") + "</Properties>";
        byte[] xlsx = withParts(
                "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"meta/c.xml\"/>"
                + "<Relationship Id=\"rId3\" Type=\"http://purl.oclc.org/ooxml/officeDocument/relationships/extendedProperties\" Target=\"/meta/a.xml\"/>"
                + "<Relationship Id=\"rId4\" Type=\"http://purl.oclc.org/ooxml/officeDocument/relationships/customProperties\" Target=\"meta/u.xml\"/>",
                "meta/c.xml", core, "meta/a.xml", app, "meta/u.xml", custom,
                "docProps/core.xml", "<cp:coreProperties xmlns:cp=\"x\"><title>default</title></cp:coreProperties>");
        DocumentProperties props = read(xlsx);
        assertEquals("moved", props.title());
        assertEquals("strict", props.company(), "only direct children of the root are read");
        assertEquals("yes", props.custom("strict"));

        // Without relationships, the default part names are read.
        byte[] fallback = withParts("", "docProps/core.xml", "<coreProperties><title> </title><creator>me</creator>"
                + "<created>yesterday</created><modified>2024-05-01T14:00:00+02:00</modified></coreProperties>",
                "docProps/app.xml", "<Properties><Application>app</Application><Manager/></Properties>");
        DocumentProperties defaults = read(fallback);
        assertNull(defaults.title(), "whitespace reads as not set");
        assertEquals("me", defaults.author());
        assertNull(defaults.created(), "a date that cannot be parsed is left out");
        assertEquals(date("2024-05-01T12:00:00Z"), defaults.modified());
        assertEquals("app", defaults.application());
        assertNull(defaults.manager());

        // A relationship to a missing part is skipped.
        byte[] missing = withParts("<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" "
                + "Target=\"docProps/none.xml\"/>");
        assertEquals(DocumentProperties.EMPTY, read(missing));
    }

    @Test
    void readsCustomValueTypes() throws IOException {
        String properties = property("I4", "<vt:i4>-7</vt:i4>")
                + property("UI8", "<vt:ui8> 18446744073709551615 </vt:ui8>")
                + property("R4", "<vt:r4>0.5</vt:r4>")
                + property("Decimal", "<vt:decimal>1e3</vt:decimal>")
                + property("BadNumber", "<vt:i4>seven</vt:i4>")
                + property("Hex", "<vt:r8>0x10</vt:r8>")
                + property("Infinite", "<vt:r8>1e999</vt:r8>")
                + property("On", "<vt:bool>1</vt:bool>")
                + property("Off", "<vt:bool> 0 </vt:bool>")
                + property("Maybe", "<vt:bool>maybe</vt:bool>")
                + property("Filetime", "<vt:filetime>2024-05-01T07:30:00-04:30</vt:filetime>")
                + property("Date", "<vt:date>2024-05</vt:date>")
                + property("NotADate", "<vt:filetime>soon</vt:filetime>")
                + property("Lpstr", "<vt:lpstr>a &amp; b</vt:lpstr>")
                + property("Bstr", "<vt:bstr><![CDATA[<c>]]></vt:bstr>")
                + property("Vector", "<vt:vector size=\"1\" baseType=\"lpwstr\"><vt:lpwstr>x</vt:lpwstr></vt:vector>")
                + property("Blob", "<vt:blob>AAAA</vt:blob>")
                + property("Currency", "<vt:cy>1.5</vt:cy>")
                + property("Empty", "<vt:lpwstr/>")
                + property("Second", "<vt:vector/><vt:blob>x</vt:blob><vt:lpwstr>second child</vt:lpwstr>")
                + property("", "<vt:lpwstr>no name</vt:lpwstr>")
                + "<property pid=\"3\"><vt:lpwstr>no name attribute</vt:lpwstr></property>"
                + "<property name=\"Self-closing\"/>"
                + "<other><property name=\"Nested\"><vt:lpwstr>x</vt:lpwstr></property></other>"
                + property("i4", "<vt:lpwstr>replaces I4</vt:lpwstr>");
        Map<String, Object> custom = read(withCustom(properties)).custom();
        Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("I4", "replaces I4");
        expected.put("UI8", 18446744073709551615.0);
        expected.put("R4", 0.5);
        expected.put("Decimal", 1000.0);
        expected.put("On", true);
        expected.put("Off", false);
        expected.put("Filetime", date("2024-05-01T12:00:00Z"));
        expected.put("Date", date("2024-05-01T00:00:00Z"));
        expected.put("NotADate", "soon");
        expected.put("Lpstr", "a & b");
        expected.put("Bstr", "<c>");
        expected.put("Empty", "");
        expected.put("Second", "second child");
        assertEquals(new ArrayList<>(expected.entrySet()), new ArrayList<>(custom.entrySet()));
    }

    @Test
    void damagedPropertyPartsNameThePart() throws IOException {
        for (String[] damaged : List.of(
                new String[] {"docProps/core.xml", "<coreProperties><title>open"},
                new String[] {"docProps/app.xml", "<!DOCTYPE p [<!ENTITY x \"y\">]><Properties/>"},
                new String[] {"docProps/custom.xml", CUSTOM_OPEN + "<property name=\"a\"><vt:lpwstr>&bogus;</vt:lpwstr></property></Properties>"})) {
            byte[] xlsx = withParts("", damaged);
            try (XlsxReader reader = XlsxReader.open(xlsx)) {
                XlsxException e = assertThrows(XlsxException.class, reader::properties);
                assertEquals(XlsxException.Kind.MALFORMED, e.kind());
                assertEquals(damaged[0], e.part());
                // Rows do not depend on the property parts.
                try (SheetReader rows = reader.worksheet(0)) {
                    assertEquals("a", rows.nextRow().getString(1));
                }
            }
        }
    }

    @Test
    void limitsTheNumberOfCustomProperties() throws IOException {
        StringBuilder many = new StringBuilder();
        for (int i = 0; i <= 10_000; i++) {
            many.append(property("p" + i, "<vt:bool>1</vt:bool>"));
        }
        try (XlsxReader reader = XlsxReader.open(withCustom(many.toString()))) {
            assertEquals(XlsxException.Kind.LIMIT_EXCEEDED, assertThrows(XlsxException.class, reader::properties).kind());
        }
        // Repeated names replace each other and do not count twice.
        StringBuilder repeated = new StringBuilder();
        for (int i = 0; i <= 10_000; i++) {
            repeated.append(property(i % 2 == 0 ? "a" : "A", "<vt:i4>" + i + "</vt:i4>"));
        }
        assertEquals(Map.of("a", 10_000.0), read(withCustom(repeated.toString())).custom());
    }

    @ParameterizedTest
    @ValueSource(strings = {"core", "custom"})
    void limitsThePropertyText(String part) throws IOException {
        String big = "x".repeat(6 * 1024 * 1024);
        byte[] xlsx;
        if (part.equals("core")) {
            xlsx = withParts("", "docProps/core.xml", "<coreProperties><title>" + big + "</title><subject>" + big + "</subject><keywords>" + big
                    + "</keywords></coreProperties>");
        } else {
            xlsx = withCustom(property("a", "<vt:lpwstr>" + big + "</vt:lpwstr>") + property("b", "<vt:lpwstr>" + big + "</vt:lpwstr>")
                    + property("c", "<vt:lpwstr>" + big + "</vt:lpwstr>"));
        }
        try (XlsxReader reader = XlsxReader.open(xlsx, ReadOptions.builder().maxTokenBytes(32 * 1024 * 1024).build())) {
            assertEquals(XlsxException.Kind.LIMIT_EXCEEDED, assertThrows(XlsxException.class, reader::properties).kind());
        }
    }

    @Test
    void readsPropertiesWrittenToAFile(@org.junit.jupiter.api.io.TempDir Path dir) throws IOException {
        Path file = dir.resolve("props.xlsx");
        try (XlsxWriter writer = XlsxWriter.create(file)) {
            writer.setProperties(full());
        }
        try (XlsxReader reader = XlsxReader.open(file)) {
            assertEquals(full(), reader.properties());
        }
        assertTrue(Files.size(file) > 0);
    }
}
