using System.Text;
using Hypaxel.Internal.Reading;
using static Hypaxel.Tests.XlsxReaderTests;

namespace Hypaxel.Tests;

public class MergedRangeTests
{
    private const string Main = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";

    private static XlsxReader Reader(byte[] bytes, XlsxReaderOptions? options = null) => new(new MemoryStream(bytes), options);

    private static byte[] Sheet(string body) => SingleSheet($"""<worksheet xmlns="{Main}">{body}</worksheet>""");

    private static byte[] SheetWithMerges(string merges, string sheetData = "<sheetData/>") =>
        Sheet($"""{sheetData}<mergeCells count="9">{merges}</mergeCells><pageMargins left="0.7" right="0.7" top="0.75" bottom="0.75" header="0.3" footer="0.3"/>""");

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

    private static readonly MergedRange[] SalesMerges = [new(0, 0, 0, 6), new(1, 1, 1, 3), new(1, 4, 1, 6)];
    private static readonly MergedRange[] LayoutMerges = [new(0, 0, 3, 0), new(0, 3, 2, 5), new(5, 1, 5, 2)];

    [Theory]
    [InlineData("excel-merges.xlsx")]
    [InlineData("libreoffice-merges.xlsx")]
    public void ReadsMergedRangesSavedByExcelAndLibreOffice(string file)
    {
        using var reader = XlsxReader.Open(TestData(file));
        Assert.Equal(SalesMerges, reader.GetMergedRanges("Sales"));
        Assert.Equal(LayoutMerges, reader.GetMergedRanges("layout"));
        Assert.Equal(SalesMerges, reader.GetMergedRanges(0));

        var table = Assert.Single(reader.GetTables("Sales"));
        Assert.Equal((2, 0, 8, 6), (table.FirstRow, table.FirstColumn, table.LastRow, table.LastColumn));
        using var rows = reader.OpenWorksheet("Sales");
        Assert.True(rows.Read());
        Assert.Equal(0, rows.Row.Index);
    }

    [Fact]
    public void ReadsTheMergedTitleSavedByNumbers()
    {
        using var reader = XlsxReader.Open(TestData("numbers.xlsx"));
        Assert.Equal([new MergedRange(1, 0, 1, 4)], reader.GetMergedRanges(0));
    }

    [Fact]
    public void MergedRangesRoundTripThroughTheWriter()
    {
        using var source = XlsxReader.Open(TestData("excel-merges.xlsx"));
        var ranges = source.GetMergedRanges("Layout");

        var bytes = Write(w =>
        {
            var sheet = w.AddWorksheet("Copy");
            sheet.AddRow("x");
            foreach (var r in ranges)
            {
                sheet.MergeCells(r.FirstRow, r.FirstColumn, r.LastRow, r.LastColumn);
            }
        });

        using var copy = Reader(bytes);
        Assert.Equal(ranges, copy.GetMergedRanges("Copy"));
        Assert.Equal(LayoutMerges, copy.GetMergedRanges(0));
    }

    [Fact]
    public void NormalisesReversedAndSkipsSingleCellRanges()
    {
        var bytes = SheetWithMerges("""<mergeCell ref="C5:A1"/><mergeCell ref="B7"/><mergeCell ref="D9:D9"/><mergeCell ref=" $A$10:$B$10 "/><x:mergeCell xmlns:x="urn:x" ref="A3:B2"></x:mergeCell>""");
        using var reader = Reader(bytes);
        Assert.Equal([new(0, 0, 4, 2), new(1, 0, 2, 1), new(9, 0, 9, 1)], reader.GetMergedRanges(0));
    }

    [Fact]
    public void ReportsZeroBasedIndexesUpToTheSheetEdges()
    {
        var bytes = SheetWithMerges("""<mergeCell ref="XFC1048575:XFD1048576"/><mergeCell ref="A1:B1"/>""");
        using var reader = Reader(bytes);
        Assert.Equal(
            [new(0, 0, 0, 1), new(CellReference.MaxRows - 2, CellReference.MaxColumns - 2, CellReference.MaxRows - 1, CellReference.MaxColumns - 1)],
            reader.GetMergedRanges(0));
    }

    [Fact]
    public void KeepsTheFileOrderOfRangesThatStartInTheSameCell()
    {
        MergedRange[] sameStart =
        [
            new(0, 0, 1, 1), new(0, 0, 0, 2), new(0, 0, 2, 0),
            .. Enumerable.Range(1, 40).Select(i => new MergedRange(0, 0, (i * 13 % 41) + 1, (i * 7 % 41) + 1)),
        ];
        MergedRange[] later = [new(1, 2, 1, 3), new(4, 0, 4, 1), new(0, 1, 0, 3)];
        var merges = string.Concat(later.Take(2).Concat(sameStart.Take(20)).Concat(later.Skip(2)).Concat(sameStart.Skip(20))
            .Select(r => $"""<mergeCell ref="{CellReference.ToRange(r.FirstRow, r.FirstColumn, r.LastRow, r.LastColumn)}"/>"""));

        using var reader = Reader(SheetWithMerges(merges));
        Assert.Equal([.. sameStart, later[2], later[0], later[1]], reader.GetMergedRanges(0));
    }

    [Theory]
    [InlineData("""<mergeCell/>""")]
    [InlineData("""<mergeCell ref=""/>""")]
    [InlineData("""<mergeCell ref="A1:"/>""")]
    [InlineData("""<mergeCell ref="A:B"/>""")]
    [InlineData("""<mergeCell ref="A1:B2:C3"/>""")]
    [InlineData("""<mergeCell ref="1A:B2"/>""")]
    [InlineData("""<mergeCell ref="A0:B2"/>""")]
    [InlineData("""<mergeCell ref="A1:XFE2"/>""")]
    [InlineData("""<mergeCell ref="A1:B1048577"/>""")]
    public void RejectsUnparseableAndOutOfSheetReferences(string merge)
    {
        using var reader = Reader(SheetWithMerges(merge));
        var e = Assert.Throws<XlsxReadException>(() => reader.GetMergedRanges(0));
        Assert.Equal(XlsxReadErrorKind.Malformed, e.Kind);
        Assert.Equal("xl/worksheets/sheet1.xml", e.Part);
        Assert.Contains("no valid cell range", e.Message);
    }

    [Fact]
    public void EnforcesMaxMergedRanges()
    {
        var merges = string.Concat(Enumerable.Range(1, 3).Select(i => $"""<mergeCell ref="A{i}:B{i}"/>"""));
        var bytes = SheetWithMerges(merges + """<mergeCell ref="C1"/>""");
        using (var reader = Reader(bytes, new XlsxReaderOptions { MaxMergedRanges = 3 }))
        {
            Assert.Equal(3, reader.GetMergedRanges(0).Count);
        }

        using (var reader = Reader(bytes, new XlsxReaderOptions { MaxMergedRanges = 2 }))
        {
            var e = Assert.Throws<XlsxReadException>(() => reader.GetMergedRanges(0));
            Assert.Equal(XlsxReadErrorKind.LimitExceeded, e.Kind);
            Assert.Contains("MaxMergedRanges", e.Message);
        }

        Assert.Equal(1_048_576, new XlsxReaderOptions().MaxMergedRanges);
        Assert.Throws<ArgumentOutOfRangeException>(() => Reader(bytes, new XlsxReaderOptions { MaxMergedRanges = 0 }));
    }

    [Fact]
    public void ReadsRowsOfASheetWhoseMergeCellsAreMalformed()
    {
        var data = """<sheetData><row r="1"><c r="A1"><v>1</v></c></row><row r="2"><c r="A2"><v>2</v></c></row></sheetData>""";
        foreach (var merges in new[] { """<mergeCell ref="nope"/>""", """<mergeCell ref="A1:B1"/><!x>""" })
        {
            var bytes = SheetWithMerges(merges, data);
            using var reader = Reader(bytes);
            using (var rows = reader.OpenWorksheet(0))
            {
                Assert.Equal([0, 1], rows.Select(r => r.Index).ToArray());
            }

            Assert.Equal(XlsxReadErrorKind.Malformed, Assert.Throws<XlsxReadException>(() => reader.GetMergedRanges(0)).Kind);
        }
    }

    [Fact]
    public void ReturnsNoRangesForSheetsWithoutThem()
    {
        using (var reader = Reader(Sheet("<sheetData/>")))
        {
            Assert.Empty(reader.GetMergedRanges(0));
        }

        using (var reader = Reader(Sheet("""<sheetData><row r="1"><c r="A1"><v>1</v></c></row></sheetData>""")))
        {
            Assert.Empty(reader.GetMergedRanges("s"));
        }

        using (var reader = Reader(SingleSheet($"""<worksheet xmlns="{Main}"/>""")))
        {
            Assert.Empty(reader.GetMergedRanges(0));
        }

        using (var reader = Reader(SheetWithMerges("")))
        {
            Assert.Empty(reader.GetMergedRanges(0));
            Assert.Throws<KeyNotFoundException>(() => reader.GetMergedRanges("Missing"));
            Assert.Throws<ArgumentOutOfRangeException>(() => reader.GetMergedRanges(1));
            Assert.Throws<ArgumentOutOfRangeException>(() => reader.GetMergedRanges(-1));
        }

        var disposed = Reader(Sheet("<sheetData/>"));
        disposed.Dispose();
        Assert.Throws<ObjectDisposedException>(() => disposed.GetMergedRanges(0));
    }

    [Fact]
    public void ReportsAMissingWorksheetPartAndIgnoresChartSheets()
    {
        const string workbook = """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Gone" sheetId="1" r:id="rId1"/><sheet name="Chart" sheetId="2" r:id="rId2"/><sheet name="NoRel" sheetId="3"/></sheets></workbook>""";
        const string rels = """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/chartsheet" Target="chartsheets/sheet1.xml"/></Relationships>""";
        using var reader = Reader(Package(("_rels/.rels", RootRels), ("xl/workbook.xml", workbook), ("xl/_rels/workbook.xml.rels", rels)));
        Assert.Equal(XlsxReadErrorKind.Malformed, Assert.Throws<XlsxReadException>(() => reader.GetMergedRanges("Gone")).Kind);
        Assert.Empty(reader.GetMergedRanges("Chart"));
        Assert.Equal(XlsxReadErrorKind.Malformed, Assert.Throws<XlsxReadException>(() => reader.GetMergedRanges("NoRel")).Kind);
    }

    [Theory]
    [InlineData(false)]
    [InlineData(true)]
    public void SkipsLargeCellDataOfAWrittenSheet(bool background)
    {
        var bytes = Write(w =>
        {
            var sheet = w.AddWorksheet("Data");
            sheet.MergeCells(0, 0, 0, 2);
            for (var i = 0; i < 20_000; i++)
            {
                sheet.AddRow(i, "text </sheetData> & <mergeCell ref=\"A1:Z9\"/>", i * 0.5);
            }

            sheet.MergeCells(19_999, 1, 20_000, 2);
        });

        using var reader = Reader(bytes, new XlsxReaderOptions { BackgroundDecompression = background });
        Assert.Equal([new(0, 0, 0, 2), new(19_999, 1, 20_000, 2)], reader.GetMergedRanges(0));
    }

    private static MergedRange[] ReadPart(string xml, int buffer)
    {
        using var reader = new Utf8XmlReader(new MemoryStream(Encoding.UTF8.GetBytes(xml)), "test.xml", buffer);
        return MergedRangeReader.Read(reader, int.MaxValue);
    }

    [Fact]
    public void FindsTheEndOfSheetDataAcrossBufferBoundaries()
    {
        var tricky = string.Concat(
            """<row r="1"><c r="A1" t="inlineStr"><is><t>sheetData &lt;/sheetData&gt;</t></is></c></row>""",
            """<!-- </sheetData> --><row><c><v><![CDATA[</sheetData><mergeCell ref="Z1:Z2"/>]]></v></c></row>""",
            """<?pi </x:sheetData>?><sheetDataX/><row/></sheetDataX><x:sheetDatum/>""");
        var xml = $"""<?xml version="1.0"?><x:worksheet xmlns:x="{Main}"><x:dimension ref="A1"/><x:sheetData>{tricky}{tricky}</x:sheetData ><x:mergeCells><x:mergeCell ref="B2:C3"/></x:mergeCells><x:extLst><x:ext/></x:extLst></x:worksheet>""";
        for (var buffer = 1; buffer <= 96; buffer++)
        {
            Assert.Equal([new MergedRange(1, 1, 2, 2)], ReadPart(xml, buffer));
        }

        Assert.Equal([new MergedRange(1, 1, 2, 2)], ReadPart(xml.Replace("x:", "", StringComparison.Ordinal).Replace("xmlns:x", "xmlns", StringComparison.Ordinal), 16));
    }

    [Fact]
    public void SkipsLongRunsThatResembleTheEndTag()
    {
        foreach (var run in new[] { new string('a', 300_000), string.Concat(Enumerable.Repeat("</sheetData", 30_000)), "</x:" + string.Concat(Enumerable.Repeat("sheetData:", 30_000)), string.Concat(Enumerable.Repeat("</sheetData ", 30_000)) })
        {
            var xml = $"""<worksheet><sheetData><row><c t="inlineStr"><is><t>{run}</t></is></c></row></sheetData><mergeCells><mergeCell ref="A1:B1"/></mergeCells></worksheet>""";
            Assert.Equal([new MergedRange(0, 0, 0, 1)], ReadPart(xml, 64 * 1024));
        }
    }

    [Theory]
    [InlineData("a", 300_000, "")]
    [InlineData("D!?", 100_000, "")]
    [InlineData("</sheetData", 30_000, "")]
    [InlineData("</sheetData ", 30_000, "")]
    [InlineData("<?a?>", 400_000, "markup")]
    [InlineData("<!---->", 300_000, "markup")]
    [InlineData("<![CDATA[]]>", 200_000, "markup")]
    [InlineData("<?a?>D<!---->sheetData<![CDATA[]]>!?", 50_000, "markup")]
    public void SkipStaysLinearOnCraftedInput(string unit, int count, string where)
    {
        var run = string.Concat(Enumerable.Repeat(unit, count));
        var text = where == "markup" ? "" : run;
        var markup = where == "markup" ? run : "";
        var xml = $"""<worksheet><sheetData><row><c t="inlineStr"><is><t>{text}</t></is></c></row>{markup}</sheetData><mergeCells><mergeCell ref="A1:B1"/></mergeCells></worksheet>""";
        using var reader = new Utf8XmlReader(new MemoryStream(Encoding.UTF8.GetBytes(xml)), "test.xml");
        Assert.Equal([new MergedRange(0, 0, 0, 1)], MergedRangeReader.Read(reader, int.MaxValue));
        Assert.InRange(reader.SkipScanned, run.Length / 2, 4L * xml.Length);
    }

    [Fact]
    public void SkipStaysLinearOnPrefixedNameRuns()
    {
        var xml = $"""<worksheet><sheetData><row><c t="inlineStr"><is><t></x:{string.Concat(Enumerable.Repeat("sheetData:", 30_000))}</t></is></c></row></sheetData><mergeCells><mergeCell ref="A1:B1"/></mergeCells></worksheet>""";
        using var reader = new Utf8XmlReader(new MemoryStream(Encoding.UTF8.GetBytes(xml)), "test.xml");
        Assert.Equal([new MergedRange(0, 0, 0, 1)], MergedRangeReader.Read(reader, int.MaxValue));
        Assert.InRange(reader.SkipScanned, 300_000, 4L * xml.Length);
    }

    [Fact]
    public void SkipsRunsOfMarkupAcrossBufferBoundaries()
    {
        var markup = string.Concat(Enumerable.Repeat("""<?a </sheetData>?><!-- </x:sheetData> --><![CDATA[</sheetData>]]>sheetData<?b?><!---->""", 4));
        var xml = $"""<x:worksheet xmlns:x="{Main}"><x:sheetData><x:row/>{markup}<x:row>{markup}</x:row>{markup}</x:sheetData><x:mergeCells><x:mergeCell ref="B2:C3"/></x:mergeCells></x:worksheet>""";
        var whole = ReadPart(xml, xml.Length + 1);
        Assert.Equal([new MergedRange(1, 1, 2, 2)], whole);
        for (var buffer = 1; buffer <= 96; buffer++)
        {
            Assert.Equal(whole, ReadPart(xml, buffer));
        }
    }

    [Theory]
    [InlineData("<sheetData><row>", "end of XML")]
    [InlineData("<sheetData><!-- open", "end of XML")]
    [InlineData("<sheetData></sheetData", "end of XML")]
    [InlineData("<sheetData><!DOCTYPE x></sheetData>", "document type")]
    [InlineData("<sheetData><!ELEMENT x></sheetData>", "markup declaration")]
    [InlineData("<sheetData></sheetData></worksheet></worksheet>", "Unbalanced")]
    public void RejectsBrokenSheetData(string body, string message)
    {
        var e = Assert.Throws<XlsxReadException>(() => ReadPart($"<worksheet>{body}", 64));
        Assert.Equal(XlsxReadErrorKind.Malformed, e.Kind);
        Assert.Contains(message, e.Message, StringComparison.OrdinalIgnoreCase);
    }
}
