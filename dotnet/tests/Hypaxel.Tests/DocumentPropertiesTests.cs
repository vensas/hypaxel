using System.IO.Compression;
using System.Text;
using DocumentFormat.OpenXml.Packaging;

namespace Hypaxel.Tests;

public class DocumentPropertiesTests
{
    private static byte[] Write(DocumentProperties? properties)
    {
        return XlsxReaderTests.Write(w =>
        {
            if (properties is not null)
            {
                w.SetProperties(properties);
            }

            w.AddWorksheet("Data").AddRow("a", 1);
        });
    }

    private static DocumentProperties Read(byte[] bytes)
    {
        using var reader = new XlsxReader(new MemoryStream(bytes));
        return reader.GetProperties();
    }

    private static DocumentProperties ReadFile(string name)
    {
        using var reader = XlsxReader.Open(TestData(name));
        return reader.GetProperties();
    }

    private static DateTimeOffset Date(int y, int m, int d, int h = 0, int mi = 0, int s = 0) => new(y, m, d, h, mi, s, TimeSpan.Zero);

    private static DocumentProperties Full() => new DocumentProperties
    {
        Title = "Quarterly <orders> & \"more\"",
        Subject = "Subject",
        Author = "Author",
        Keywords = "a; b",
        Description = "  line one\nline two\r\n",
        Category = "Category",
        Status = "Final",
        LastModifiedBy = "Editor",
        Company = "Company",
        Manager = "Manager",
        Application = "Report service",
        Created = Date(2024, 5, 1, 12, 0, 0),
        Modified = Date(2024, 5, 2, 8, 30, 15),
    }
        .SetCustom("Text", "value _x0041_ \U0001F600")
        .SetCustom("Number", -1.5e-7)
        .SetCustom("Integer", 42)
        .SetCustom("Yes", true)
        .SetCustom("No", false)
        .SetCustom("When", Date(1900, 1, 1))
        .SetCustom("Name with \"quotes\" & <brackets>\tand tab", "x");

    private static List<string> PartNames(byte[] bytes)
    {
        using var zip = new ZipArchive(new MemoryStream(bytes), ZipArchiveMode.Read);
        return zip.Entries.Select(e => e.FullName).ToList();
    }

    private static string Part(byte[] bytes, string name)
    {
        using var zip = new ZipArchive(new MemoryStream(bytes), ZipArchiveMode.Read);
        using var reader = new StreamReader(zip.GetEntry(name)!.Open(), Encoding.UTF8);
        return reader.ReadToEnd();
    }

    private static void AssertSame(DocumentProperties expected, DocumentProperties actual)
    {
        Assert.Equal(
            (expected.Title, expected.Subject, expected.Author, expected.Keywords, expected.Description, expected.Category, expected.Status),
            (actual.Title, actual.Subject, actual.Author, actual.Keywords, actual.Description, actual.Category, actual.Status));
        Assert.Equal(
            (expected.LastModifiedBy, expected.Created, expected.Modified, expected.Company, expected.Manager, expected.Application),
            (actual.LastModifiedBy, actual.Created, actual.Modified, actual.Company, actual.Manager, actual.Application));
        Assert.Equal(expected.Custom, actual.Custom);
    }

    [Fact]
    public void OutputWithoutPropertiesIsUnchanged()
    {
        var plain = Write(null);
        Assert.Equal(plain, Write(new DocumentProperties()));
        Assert.DoesNotContain(PartNames(plain), n => n.StartsWith("docProps/", StringComparison.Ordinal));
        Assert.True(Read(plain).IsEmpty);
    }

    [Fact]
    public void PropertiesRoundTrip()
    {
        var bytes = Write(Full());
        var names = PartNames(bytes);
        Assert.Contains("docProps/core.xml", names);
        Assert.Contains("docProps/app.xml", names);
        Assert.Contains("docProps/custom.xml", names);

        // The parts come after the workbook relationships and before the content types, as in the Rust core.
        Assert.Equal(["xl/_rels/workbook.xml.rels", "docProps/core.xml", "docProps/app.xml", "docProps/custom.xml", "[Content_Types].xml", "_rels/.rels"], names[^6..]);

        var read = Read(bytes);
        AssertSame(Full(), read);
        Assert.Equal(42.0, read.GetCustom("integer"));
        Assert.Equal(true, read.GetCustom("YES"));
        Assert.Null(read.GetCustom("missing"));
        Assert.Equal(TimeSpan.Zero, read.Created!.Value.Offset);
    }

    [Fact]
    public void WritesTheXmlOfTheRustCore()
    {
        var bytes = Write(Full());
        Assert.Equal(
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:dcmitype=\"http://purl.org/dc/dcmitype/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
            + "<dc:title>Quarterly &lt;orders&gt; &amp; &quot;more&quot;</dc:title><dc:subject>Subject</dc:subject><dc:creator>Author</dc:creator><cp:keywords>a; b</cp:keywords>"
            + "<dc:description>  line one&#10;line two&#13;&#10;</dc:description><cp:lastModifiedBy>Editor</cp:lastModifiedBy><cp:category>Category</cp:category><cp:contentStatus>Final</cp:contentStatus>"
            + "<dcterms:created xsi:type=\"dcterms:W3CDTF\">2024-05-01T12:00:00Z</dcterms:created><dcterms:modified xsi:type=\"dcterms:W3CDTF\">2024-05-02T08:30:15Z</dcterms:modified></cp:coreProperties>",
            Part(bytes, "docProps/core.xml"));
        Assert.Equal(
            "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/extended-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\">"
            + "<Application>Report service</Application><Manager>Manager</Manager><Company>Company</Company></Properties>",
            Part(bytes, "docProps/app.xml"));
        var custom = Part(bytes, "docProps/custom.xml");
        Assert.StartsWith("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Properties xmlns=\"http://schemas.openxmlformats.org/officeDocument/2006/custom-properties\" xmlns:vt=\"http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes\"><property fmtid=\"{D5CDD505-2E9C-101B-9397-08002B2CF9AE}\" pid=\"2\" name=\"Text\"><vt:lpwstr>value _x0041_ \U0001F600</vt:lpwstr></property>", custom);
        Assert.Contains("pid=\"4\" name=\"Integer\"><vt:r8>42</vt:r8></property>", custom);
        Assert.Contains("name=\"Yes\"><vt:bool>true</vt:bool>", custom);
        Assert.Contains("name=\"When\"><vt:filetime>1900-01-01T00:00:00Z</vt:filetime>", custom);
        Assert.EndsWith("pid=\"8\" name=\"Name with &quot;quotes&quot; &amp; &lt;brackets&gt;&#9;and tab\"><vt:lpwstr>x</vt:lpwstr></property></Properties>", custom);

        var rels = Part(bytes, "_rels/.rels");
        Assert.EndsWith(
            "Target=\"xl/workbook.xml\"/><Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/>"
            + "<Relationship Id=\"rId3\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/extended-properties\" Target=\"docProps/app.xml\"/>"
            + "<Relationship Id=\"rId4\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/custom-properties\" Target=\"docProps/custom.xml\"/></Relationships>",
            rels);
        Assert.EndsWith(
            "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>"
            + "<Override PartName=\"/docProps/app.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\"/>"
            + "<Override PartName=\"/docProps/custom.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.custom-properties+xml\"/></Types>",
            Part(bytes, "[Content_Types].xml"));
    }

    [Fact]
    public void TheOpenXmlSdkReadsAndValidatesTheProperties()
    {
        var bytes = Write(Full());
        using (var workbook = new Workbook(bytes))
        {
            workbook.AssertValid();
        }

        using var document = SpreadsheetDocument.Open(new MemoryStream(bytes), false);
        var core = document.PackageProperties;
        Assert.Equal("Quarterly <orders> & \"more\"", core.Title);
        Assert.Equal("Author", core.Creator);
        Assert.Equal("Final", core.ContentStatus);
        Assert.Equal("  line one\nline two\r\n", core.Description);
        Assert.Equal(new DateTime(2024, 5, 2, 8, 30, 15, DateTimeKind.Utc), core.Modified!.Value.ToUniversalTime());

        var app = document.ExtendedFilePropertiesPart!.Properties;
        Assert.Equal(("Company", "Manager", "Report service"), (app.Company!.Text, app.Manager!.Text, app.Application!.Text));

        var custom = document.CustomFilePropertiesPart!.Properties.Elements<DocumentFormat.OpenXml.CustomProperties.CustomDocumentProperty>().ToList();
        Assert.Equal(["Text", "Number", "Integer", "Yes", "No", "When", "Name with \"quotes\" & <brackets>\tand tab"], custom.Select(p => p.Name!.Value));
        Assert.Equal("value _x0041_ \U0001F600", custom[0].VTLPWSTR!.Text);
        Assert.Equal(-1.5e-7, double.Parse(custom[1].VTDouble!.Text, System.Globalization.CultureInfo.InvariantCulture));
        Assert.Equal("true", custom[3].VTBool!.Text);
        Assert.Equal("1900-01-01T00:00:00Z", custom[5].VTFileTime!.Text);
    }

    [Fact]
    public void OnlyThePartsInUseAreWritten()
    {
        var core = Write(new DocumentProperties { Title = "t" });
        var names = PartNames(core);
        Assert.Contains("docProps/core.xml", names);
        Assert.DoesNotContain("docProps/app.xml", names);
        Assert.DoesNotContain("docProps/custom.xml", names);
        Assert.Contains("rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties", Part(core, "_rels/.rels"));

        var custom = Write(new DocumentProperties().SetCustom("k", "v"));
        names = PartNames(custom);
        Assert.Contains("docProps/custom.xml", names);
        Assert.DoesNotContain("docProps/core.xml", names);
        Assert.DoesNotContain("docProps/app.xml", names);
        Assert.Contains("rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/custom-properties", Part(custom, "_rels/.rels"));
        Assert.Equal("v", Read(custom).GetCustom("K"));

        var app = Write(new DocumentProperties { Company = "c" });
        Assert.Equal(["docProps/app.xml"], PartNames(app).Where(n => n.StartsWith("docProps/", StringComparison.Ordinal)));
        Assert.Equal("c", Read(app).Company);
        using var workbook = new Workbook(app);
        workbook.AssertValid();
    }

    [Fact]
    public void TheSamePropertiesGiveTheSameBytes()
    {
        Assert.Equal(Write(Full()), Write(Full()));
        var later = Full();
        later.Created = Date(2024, 5, 1, 12, 0, 1);
        Assert.NotEqual(Write(Full()), Write(later));
    }

    [Fact]
    public void ALaterCallReplacesThePropertiesAndLaterChangesAreNotWritten()
    {
        var first = new DocumentProperties { Title = "first" };
        var second = new DocumentProperties { Author = "second" }.SetCustom("k", 1);
        var bytes = XlsxReaderTests.Write(w =>
        {
            w.SetProperties(first);
            w.AddWorksheet("S").AddRow(1);
            w.SetProperties(second);
            second.Author = "changed";
            second.SetCustom("other", 2);
        });
        var read = Read(bytes);
        Assert.Equal(((string?)null, "second"), (read.Title, read.Author));
        Assert.Equal([("k", (object)1.0)], read.Custom.Select(p => (p.Name, p.Value)));

        // Empty properties remove earlier ones.
        var cleared = XlsxReaderTests.Write(w =>
        {
            w.SetProperties(first);
            w.SetProperties(new DocumentProperties());
        });
        Assert.DoesNotContain(PartNames(cleared), n => n.StartsWith("docProps/", StringComparison.Ordinal));
    }

    [Fact]
    public void CustomReplacesANameIgnoringCase()
    {
        var properties = new DocumentProperties().SetCustom("Rev", 1).SetCustom("REV", 2).SetCustom("other", "x");
        Assert.Equal([("Rev", (object)2.0), ("other", "x")], properties.Custom.Select(p => (p.Name, p.Value)));
        Assert.Equal(2.0, properties.GetCustom("rev"));
        Assert.True(properties.RemoveCustom("OTHER"));
        Assert.False(properties.RemoveCustom("other"));
        Assert.Single(properties.Custom);
        Assert.Throws<ArgumentNullException>(() => properties.SetCustom(null!, 1));
        Assert.Throws<ArgumentNullException>(() => properties.SetCustom("n", (string)null!));
    }

    [Fact]
    public void InvalidPropertiesAreRejectedWhenSet()
    {
        var stream = new MemoryStream();
        using var writer = new XlsxWriter(stream);
        DocumentProperties[] invalid =
        [
            new() { Title = "bell\u0007" },
            new() { Application = "\uFFFE" },
            new() { Company = "lone \uD800 surrogate" },
            new DocumentProperties().SetCustom("", 1),
            new DocumentProperties().SetCustom(new string('x', 256), 1),
            new DocumentProperties().SetCustom("n", double.PositiveInfinity),
            new DocumentProperties().SetCustom("n", double.NaN),
            new DocumentProperties().SetCustom("n", "nul\0"),
            new DocumentProperties().SetCustom("bad\u001F", "x"),
        ];
        foreach (var properties in invalid)
        {
            Assert.Throws<ArgumentException>(() => writer.SetProperties(properties));
        }

        Assert.Throws<ArgumentNullException>(() => writer.SetProperties(null!));

        // Tabs, line breaks, 255 characters (a surrogate pair counts once) and emoji are fine.
        writer.SetProperties(new DocumentProperties { Title = "tab\tand\nnew line\r" }
            .SetCustom(new string('x', 254) + "\U0001F600", 1.5));
        writer.Complete();
        Assert.Throws<InvalidOperationException>(() => writer.SetProperties(new DocumentProperties()));
    }

    [Fact]
    public void DatesAreWrittenInUtcWithoutFractions()
    {
        var local = new DateTimeOffset(2024, 5, 1, 14, 0, 0, 750, TimeSpan.FromHours(2));
        var bytes = Write(new DocumentProperties { Created = local, Modified = DateTimeOffset.MinValue }.SetCustom("Due", DateTimeOffset.MaxValue));
        Assert.Contains(">2024-05-01T12:00:00Z<", Part(bytes, "docProps/core.xml"));
        var read = Read(bytes);
        Assert.Equal(Date(2024, 5, 1, 12, 0, 0), read.Created);
        Assert.Equal(Date(1, 1, 1), read.Modified);
        Assert.Equal(Date(9999, 12, 31, 23, 59, 59), read.GetCustom("due"));
    }

    [Fact]
    public void ParsesTheW3cdtfFormsProducersWrite()
    {
        var noon = Date(2024, 5, 1, 12, 0, 0);
        Assert.Equal(Date(2024, 2, 29, 23, 59, 58), DocumentProperties.ParseDate("2024-02-29T23:59:58Z"));
        Assert.Equal(noon, DocumentProperties.ParseDate("2024-05-01T12:00:00.123456789Z"));
        Assert.Equal(noon, DocumentProperties.ParseDate("2024-05-01T14:00:00+02:00"));
        Assert.Equal(noon, DocumentProperties.ParseDate("2024-05-01T07:30:00-04:30"));
        Assert.Equal(noon, DocumentProperties.ParseDate("2024-05-01T12:00:00"));
        Assert.Equal(noon, DocumentProperties.ParseDate("2024-05-01t12:00z"));
        Assert.Equal(noon, DocumentProperties.ParseDate("2024-05-01 12:00:00Z"));
        Assert.Equal(Date(2024, 5, 1), DocumentProperties.ParseDate(" 2024-05-01 "));
        Assert.Equal(Date(2024, 5, 1), DocumentProperties.ParseDate("2024-05"));
        Assert.Equal(Date(2024, 1, 1), DocumentProperties.ParseDate("2024"));
        Assert.Equal(Date(2024, 5, 1, 12, 0, 59), DocumentProperties.ParseDate("2024-05-01T12:00:60Z"));
        Assert.Equal(Date(1, 1, 1), DocumentProperties.ParseDate("0001-01-01T00:00:00Z"));
        Assert.Equal(Date(9999, 12, 31, 23, 59, 59), DocumentProperties.ParseDate("9999-12-31T23:59:59Z"));
        string[] bad =
        [
            "", "yesterday", "2024-13-01", "2024-02-30", "2023-02-29", "2024-05-01T25:00:00Z", "2024-05-01T12:00:00X", "2024-05-01T12:00:00+2",
            "2024-05-01T12:00:00+02-00", "2024-05-01T12:00:00+24:00", "2024-05-01T12:00:00.Z", "2024-05-01T12", "2024-05-01T12-00", "0000-01-01",
            "0001-01-01T00:00:00+00:01", "9999-12-31T23:59:59-00:01", "2024-05-01T12:00:00Z junk", "2024-5-1",
        ];
        foreach (var text in bad)
        {
            Assert.True(DocumentProperties.ParseDate(text) is null, text);
        }
    }

    [Fact]
    public void ReadsPropertiesSavedByLibreOffice()
    {
        // Written by Hypaxel with properties like Full, then converted by LibreOffice, which reorders the custom
        // properties by name, writes booleans as 1 and splits keywords at semicolons.
        var properties = ReadFile("libreoffice-properties.xlsx");
        Assert.Equal("Quarterly orders", properties.Title);
        Assert.Equal("Order export", properties.Subject);
        Assert.Equal("Reporting service", properties.Author);
        Assert.Equal("orders export", properties.Keywords);
        Assert.Equal("Generated test workbook", properties.Description);
        Assert.Equal("Reports", properties.Category);
        Assert.Equal("Draft", properties.Status);
        Assert.Null(properties.LastModifiedBy); // an empty element reads as not set
        Assert.Equal("Example Corp", properties.Company);
        Assert.Equal("Operations", properties.Manager);
        Assert.StartsWith("LibreOffice/", properties.Application);
        Assert.Equal(Date(2026, 3, 14, 9, 26, 53), properties.Created);
        Assert.Equal(Date(2026, 3, 15, 17, 0, 0), properties.Modified);
        Assert.Equal(
            [("Approved", (object)true), ("Department", "Sales"), ("Due", Date(2026, 4, 1)), ("Ratio", 0.25), ("Revision", 7.0)],
            properties.Custom.Select(p => (p.Name, p.Value)));
    }

    [Fact]
    public void ReadsPropertiesSavedByExcelAndOthers()
    {
        var excel = ReadFile("excel.xlsx");
        Assert.Equal("Microsoft Macintosh Excel", excel.Application);
        Assert.Equal(Date(2026, 11, 21, 19, 7, 28), excel.Created);
        Assert.Equal(Date(2026, 11, 21, 19, 7, 28), excel.Modified);
        Assert.Null(excel.Author);
        Assert.Empty(excel.Custom);

        // LibreOffice writes empty elements for fields that are not set.
        var libreOffice = ReadFile("libreoffice.xlsx");
        Assert.Equal(((string?)null, (string?)null, (string?)null), (libreOffice.Title, libreOffice.Author, libreOffice.LastModifiedBy));

        // Google Sheets writes no property parts at all.
        Assert.True(ReadFile("google-sheets.xlsx").IsEmpty);
        foreach (var file in new[] { "numbers.xlsx", "excel-merges.xlsx", "libreoffice-merges.xlsx", "excel-totals.xlsx" })
        {
            ReadFile(file);
        }
    }

    [Fact]
    public void RowsStillReadAfterProperties()
    {
        var bytes = Write(Full());
        using var reader = new XlsxReader(new MemoryStream(bytes));
        AssertSame(Full(), reader.GetProperties());
        using var rows = reader.OpenWorksheet(0);
        Assert.True(rows.Read());
        Assert.Equal(ExcelValue.FromString("a"), rows.Row[1]);
        AssertSame(Full(), reader.GetProperties());
    }

    private const string CoreNs = """xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:dcterms="http://purl.org/dc/terms/" """;

    private static byte[] WithParts(string rels, params (string, string)[] parts)
    {
        const string workbook = """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheets/></workbook>""";
        var root = $"""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>{rels}</Relationships>""";
        return XlsxReaderTests.Package([("_rels/.rels", root), ("xl/workbook.xml", workbook), .. parts]);
    }

    [Fact]
    public void FollowsThePackageRelationshipsIncludingStrict()
    {
        var bytes = WithParts(
            """<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="/meta/c.xml"/><Relationship Id="rId3" Type="http://purl.oclc.org/ooxml/officeDocument/relationships/extendedProperties" Target="meta/a.xml"/><Relationship Id="rId4" Type="http://purl.oclc.org/ooxml/officeDocument/relationships/customProperties" Target="./meta/u.xml"/>""",
            ("meta/c.xml", $"""<cp:coreProperties {CoreNs}><dc:title>T</dc:title><cp:keywords><![CDATA[a & b]]></cp:keywords><dcterms:created>not a date</dcterms:created><dcterms:modified>2024-05-01T14:00:00+02:00</dcterms:modified></cp:coreProperties>"""),
            ("meta/a.xml", """<Properties xmlns="http://purl.oclc.org/ooxml/officeDocument/extendedProperties" xmlns:vt="v"><HeadingPairs><vt:vector size="2"><vt:variant><vt:lpstr>Company</vt:lpstr></vt:variant></vt:vector></HeadingPairs><Company>Strict Ltd</Company><Manager/><Application>  </Application></Properties>"""),
            ("meta/u.xml", """
                <Properties xmlns="c" xmlns:vt="v">
                  <property fmtid="{D5CDD505-2E9C-101B-9397-08002B2CF9AE}" pid="2" name="Int"><vt:i4> 7 </vt:i4></property>
                  <property pid="3" name="Big"><vt:ui8>18446744073709551615</vt:ui8></property>
                  <property pid="4" name="Flag"><vt:bool>0</vt:bool></property>
                  <property pid="5" name="BadFlag"><vt:bool>yes</vt:bool></property>
                  <property pid="6" name="Vector"><vt:vector size="1" baseType="lpstr"><vt:lpstr>x</vt:lpstr></vt:vector></property>
                  <property pid="7" name="Blob"><vt:blob>AAAA</vt:blob></property>
                  <property pid="8" name="When"><vt:date>2024-05-01</vt:date></property>
                  <property pid="9" name="Someday"><vt:filetime>someday</vt:filetime></property>
                  <property pid="10" name="Empty"><vt:lpwstr/></property>
                  <property pid="11" name="int"><vt:lpstr>replaced</vt:lpstr></property>
                  <property pid="12"><vt:lpwstr>no name</vt:lpwstr></property>
                  <property pid="13" name="NoValue"/>
                  <property pid="14" name="Nan"><vt:r8>NaN</vt:r8></property>
                  <property pid="15" name="Bstr"><vt:bstr>b</vt:bstr></property>
                  <property pid="16" name="Dec"><vt:decimal>1.25</vt:decimal></property>
                </Properties>
                """));
        var properties = Read(bytes);
        Assert.Equal(("T", "a & b", (DateTimeOffset?)null, (DateTimeOffset?)Date(2024, 5, 1, 12, 0, 0)), (properties.Title, properties.Keywords, properties.Created, properties.Modified));
        Assert.Equal(("Strict Ltd", (string?)null, (string?)null), (properties.Company, properties.Manager, properties.Application));
        Assert.Equal(
            [
                ("Int", (object)"replaced"), ("Big", 18446744073709551615.0), ("Flag", false), ("When", Date(2024, 5, 1)), ("Someday", "someday"),
                ("Empty", ""), ("Bstr", "b"), ("Dec", 1.25),
            ],
            properties.Custom.Select(p => (p.Name, p.Value)));
    }

    [Fact]
    public void FallsBackToTheDefaultPartNames()
    {
        var bytes = WithParts(
            string.Empty,
            ("docProps/core.xml", $"""<cp:coreProperties {CoreNs}><dc:creator>Fallback</dc:creator></cp:coreProperties>"""),
            ("docProps/app.xml", """<Properties><Company>Co</Company></Properties>"""));
        var properties = Read(bytes);
        Assert.Equal(("Fallback", "Co"), (properties.Author, properties.Company));

        // A relationship to a missing part reads as no properties.
        var missing = WithParts("""<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="gone.xml"/>""");
        Assert.True(Read(missing).IsEmpty);
    }

    [Fact]
    public void DamagedPropertyPartsAreReportedWithTheirName()
    {
        foreach (var (part, content) in new[]
        {
            ("docProps/core.xml", $"""<cp:coreProperties {CoreNs}><dc:title>open"""),
            ("docProps/app.xml", """<!DOCTYPE x [<!ENTITY a "b">]><Properties/>"""),
            ("docProps/custom.xml", """<Properties><property name="a"><vt:lpwstr xmlns:vt="v">&bogus;</vt:lpwstr></property></Properties>"""),
        })
        {
            var error = Assert.Throws<XlsxReadException>(() => Read(WithParts(string.Empty, (part, content))));
            Assert.Equal(XlsxReadErrorKind.Malformed, error.Kind);
            Assert.Equal(part, error.Part);
        }
    }

    [Fact]
    public void PropertiesAreBounded()
    {
        var many = new StringBuilder("<Properties>");
        for (var i = 0; i <= 10_000; i++)
        {
            many.Append("<property name=\"p").Append(i).Append("\"><vt:bool xmlns:vt=\"v\">1</vt:bool></property>");
        }

        var error = Assert.Throws<XlsxReadException>(() => Read(WithParts(string.Empty, ("docProps/custom.xml", many.Append("</Properties>").ToString()))));
        Assert.Equal(XlsxReadErrorKind.LimitExceeded, error.Kind);

        // Text is split into many tokens, so that the token limit does not catch it first.
        var chunk = new string('x', 60_000) + "<!---->";
        var text = new StringBuilder($"<cp:coreProperties {CoreNs}><dc:title>");
        for (var i = 0; i < 300; i++)
        {
            text.Append(chunk);
        }

        error = Assert.Throws<XlsxReadException>(() => Read(WithParts(string.Empty, ("docProps/core.xml", text.Append("</dc:title></cp:coreProperties>").ToString()))));
        Assert.Equal(XlsxReadErrorKind.LimitExceeded, error.Kind);
        Assert.Equal("docProps/core.xml", error.Part);
    }

    private static string TestData(string name)
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir is not null; dir = dir.Parent)
        {
            var path = Path.Combine(dir.FullName, "testdata", "reader", name);
            if (File.Exists(path))
            {
                return path;
            }
        }

        throw new FileNotFoundException($"testdata/reader/{name} was not found above {AppContext.BaseDirectory}.");
    }
}
