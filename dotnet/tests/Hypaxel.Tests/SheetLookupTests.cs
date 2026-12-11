using static Hypaxel.Tests.XlsxReaderTests;

namespace Hypaxel.Tests;

public class SheetLookupTests
{
    private const string Workbook = """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Gone" sheetId="1" r:id="rId1"/><sheet name="NoRel" sheetId="2"/></sheets></workbook>""";
    private const string Rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""";

    private static XlsxReader Reader() =>
        new(new MemoryStream(Package(("_rels/.rels", RootRels), ("xl/workbook.xml", Workbook), ("xl/_rels/workbook.xml.rels", Rels))));

    public static TheoryData<string> Lookups => ["rows", "tables", "merged ranges"];

    private static object Lookup(XlsxReader reader, string lookup, int index) => lookup switch
    {
        "rows" => reader.OpenWorksheet(index),
        "tables" => reader.GetTables(index),
        _ => reader.GetMergedRanges(index),
    };

    [Theory]
    [MemberData(nameof(Lookups))]
    public void RejectsAnIndexOutOfRange(string lookup)
    {
        using var reader = Reader();
        foreach (var index in new[] { 2, -1 })
        {
            var e = Assert.Throws<ArgumentOutOfRangeException>(() => Lookup(reader, lookup, index));
            Assert.Equal("index", e.ParamName);
            Assert.Equal(index, e.ActualValue);
            Assert.StartsWith("The workbook has 2 sheet(s).", e.Message, StringComparison.Ordinal);
        }
    }

    [Theory]
    [MemberData(nameof(Lookups))]
    public void ChecksForDisposalBeforeTheIndex(string lookup)
    {
        var reader = Reader();
        reader.Dispose();
        Assert.Throws<ObjectDisposedException>(() => Lookup(reader, lookup, 0));
        Assert.Throws<ObjectDisposedException>(() => Lookup(reader, lookup, 2));
    }

    [Theory]
    [InlineData("rows")]
    [InlineData("merged ranges")]
    public void ReportsASheetWithoutAWorksheetRelationship(string lookup)
    {
        using var reader = Reader();
        var e = Assert.Throws<XlsxReadException>(() => Lookup(reader, lookup, 1));
        Assert.Equal(XlsxReadErrorKind.Malformed, e.Kind);
        Assert.Equal("xl/workbook.xml", e.Part);
        Assert.Equal("xl/workbook.xml: Sheet 'NoRel' has no relationship to a worksheet part.", e.Message);
    }

    [Theory]
    [InlineData("rows")]
    [InlineData("merged ranges")]
    public void ReportsAMissingWorksheetPart(string lookup)
    {
        using var reader = Reader();
        var e = Assert.Throws<XlsxReadException>(() => Lookup(reader, lookup, 0));
        Assert.Equal(XlsxReadErrorKind.Malformed, e.Kind);
        Assert.Equal("xl/worksheets/sheet1.xml", e.Part);
        Assert.Equal("xl/worksheets/sheet1.xml: The worksheet part of sheet 'Gone' is missing.", e.Message);
    }

    [Fact]
    public void FindsNoTablesWithoutAWorksheetPart()
    {
        using var reader = Reader();
        Assert.Empty(reader.GetTables(0));
        Assert.Empty(reader.GetTables(1));
    }
}
