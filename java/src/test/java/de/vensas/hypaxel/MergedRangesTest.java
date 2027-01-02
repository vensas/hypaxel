package de.vensas.hypaxel;

import static de.vensas.hypaxel.ReaderTest.ROOT_RELS;
import static de.vensas.hypaxel.ReaderTest.dump;
import static de.vensas.hypaxel.ReaderTest.pkg;
import static de.vensas.hypaxel.ReaderTest.singleSheet;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Reading merged ranges with {@link XlsxReader#mergedRanges(int)}. */
class MergedRangesTest {
    private static final String MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final List<MergedRange> SALES = List.of(new MergedRange(1, 1, 1, 7), new MergedRange(2, 2, 2, 4), new MergedRange(2, 5, 2, 7));
    private static final List<MergedRange> LAYOUT = List.of(new MergedRange(1, 1, 4, 1), new MergedRange(1, 4, 3, 6), new MergedRange(6, 2, 6, 3));

    private static byte[] testdata(String file) throws IOException {
        return Files.readAllBytes(Path.of("..", "testdata", "reader", file));
    }

    static byte[] sheetWithMerges(String merges, String sheetData) {
        return singleSheet("<worksheet xmlns=\"" + MAIN_NS + "\">" + sheetData + "<mergeCells count=\"9\">" + merges
                + "</mergeCells><pageMargins left=\"0.7\" right=\"0.7\" top=\"0.75\" bottom=\"0.75\" header=\"0.3\" footer=\"0.3\"/></worksheet>", "");
    }

    private static List<MergedRange> merged(byte[] xlsx) throws IOException {
        return merged(xlsx, ReadOptions.DEFAULT);
    }

    private static List<MergedRange> merged(byte[] xlsx, ReadOptions options) throws IOException {
        try (XlsxReader reader = XlsxReader.open(xlsx, options)) {
            return reader.mergedRanges(0);
        }
    }

    private static XlsxException mergedError(byte[] xlsx, ReadOptions options) throws IOException {
        try (XlsxReader reader = XlsxReader.open(xlsx, options)) {
            return assertThrows(XlsxException.class, () -> reader.mergedRanges(0));
        }
    }

    /** {@code testdata/reader/*-merges.xlsx} hold horizontal, vertical and block merges and merges above a table. */
    @ParameterizedTest
    @ValueSource(strings = {"excel-merges.xlsx", "libreoffice-merges.xlsx"})
    void readsMergedRangesSavedByExcelAndLibreOffice(String file) throws IOException {
        try (XlsxReader reader = XlsxReader.open(testdata(file))) {
            assertEquals(SALES, reader.mergedRanges("Sales"));
            assertEquals(LAYOUT, reader.mergedRanges("layout"));
            assertEquals(SALES, reader.mergedRanges(0));
            List<ExcelTable> tables = reader.tables("Sales");
            assertEquals(1, tables.size());
            ExcelTable table = tables.get(0);
            assertEquals(List.of(3, 1, 9, 7), List.of(table.firstRow(), table.firstColumn(), table.lastRow(), table.lastColumn()));
            try (SheetReader rows = reader.worksheet("Sales")) {
                assertEquals(1, rows.nextRow().number());
            }
        }
    }

    @Test
    void readsTheMergedTitleSavedByNumbers() throws IOException {
        assertEquals(List.of(new MergedRange(2, 1, 2, 5)), merged(testdata("numbers.xlsx")));
    }

    @Test
    void mergedRangesRoundTripThroughTheWriter() throws IOException {
        List<MergedRange> ranges;
        try (XlsxReader source = XlsxReader.open(testdata("excel-merges.xlsx"))) {
            ranges = source.mergedRanges("Layout");
        }
        byte[] copy = Xlsx.write(writer -> {
            Worksheet sheet = writer.addWorksheet("Copy");
            sheet.beginRow().write("x").endRow();
            for (MergedRange m : ranges) {
                sheet.mergeCells(m.firstRow(), m.firstColumn(), m.lastRow(), m.lastColumn());
            }
        });
        assertEquals(ranges, merged(copy));
        assertEquals(LAYOUT, merged(copy));
    }

    @Test
    void normalisesReversedAndSkipsSingleCellRanges() throws IOException {
        byte[] xlsx = sheetWithMerges("<mergeCell ref=\"C5:A1\"/><mergeCell ref=\"B7\"/><mergeCell ref=\"D9:D9\"/><mergeCell ref=\" $A$10:$B$10 \"/>"
                + "<x:mergeCell xmlns:x=\"urn:x\" ref=\"A3:B2\"></x:mergeCell>", "<sheetData/>");
        assertEquals(List.of(new MergedRange(1, 1, 5, 3), new MergedRange(2, 1, 3, 2), new MergedRange(10, 1, 10, 2)), merged(xlsx));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<mergeCell/>", "<mergeCell ref=\"\"/>", "<mergeCell ref=\"A1:\"/>", "<mergeCell ref=\"A:B\"/>",
        "<mergeCell ref=\"A1:B2:C3\"/>", "<mergeCell ref=\"1A:B2\"/>", "<mergeCell ref=\"A0:B2\"/>", "<mergeCell ref=\"A1:XFE2\"/>",
        "<mergeCell ref=\"A1:B1048577\"/>"})
    void rejectsUnparseableAndOutOfSheetReferences(String merge) throws IOException {
        XlsxException e = mergedError(sheetWithMerges(merge, "<sheetData/>"), ReadOptions.DEFAULT);
        assertEquals(XlsxException.Kind.MALFORMED, e.kind());
        assertEquals("xl/worksheets/sheet1.xml", e.part());
        assertTrue(e.getMessage().contains("no valid cell range"), e.getMessage());
    }

    @Test
    void enforcesMaxMergedRanges() throws IOException {
        StringBuilder merges = new StringBuilder();
        for (int i = 1; i <= 3; i++) {
            merges.append("<mergeCell ref=\"A").append(i).append(":B").append(i).append("\"/>");
        }
        merges.append("<mergeCell ref=\"C1\"/>");
        byte[] xlsx = sheetWithMerges(merges.toString(), "<sheetData/>");
        assertEquals(3, merged(xlsx, ReadOptions.builder().maxMergedRanges(3).build()).size());
        XlsxException e = mergedError(xlsx, ReadOptions.builder().maxMergedRanges(2).build());
        assertEquals(XlsxException.Kind.LIMIT_EXCEEDED, e.kind());
        assertTrue(e.getMessage().contains("maxMergedRanges"), e.getMessage());
        assertEquals(1 << 20, ReadOptions.DEFAULT.maxMergedRanges());
        assertEquals(XlsxException.Kind.INVALID_ARGUMENT,
                assertThrows(XlsxException.class, () -> ReadOptions.builder().maxMergedRanges(0)).kind());
    }

    @ParameterizedTest
    @ValueSource(strings = {"<mergeCell ref=\"nope\"/>", "<mergeCell ref=\"A1:B1\"/><!x>"})
    void rowsIgnoreMalformedMergeCells(String merges) throws IOException {
        String sheetData = "<sheetData><row r=\"1\"><c r=\"A1\"><v>1</v></c></row><row r=\"2\"><c r=\"A2\"><v>2</v></c></row></sheetData>";
        byte[] xlsx = sheetWithMerges(merges, sheetData);
        assertEquals(List.of("1: [1]", "2: [2]"), dump(xlsx, "S"));
        assertEquals(XlsxException.Kind.MALFORMED, mergedError(xlsx, ReadOptions.DEFAULT).kind());
    }

    @Test
    void sheetsWithoutMergedRangesHaveNone() throws IOException {
        for (String sheet : List.of("<worksheet xmlns=\"" + MAIN_NS + "\"><sheetData/></worksheet>",
                "<worksheet xmlns=\"" + MAIN_NS + "\"><sheetData><row r=\"1\"><c r=\"A1\"><v>1</v></c></row></sheetData></worksheet>",
                "<worksheet xmlns=\"" + MAIN_NS + "\"/>")) {
            assertEquals(List.of(), merged(singleSheet(sheet, "")));
        }
        try (XlsxReader reader = XlsxReader.open(sheetWithMerges("", "<sheetData/>"))) {
            List<MergedRange> none = reader.mergedRanges(0);
            assertEquals(List.of(), none);
            assertThrows(UnsupportedOperationException.class, () -> none.add(new MergedRange(1, 1, 2, 2)));
            assertEquals(XlsxException.Kind.SHEET_NOT_FOUND, assertThrows(XlsxException.class, () -> reader.mergedRanges("Missing")).kind());
            for (int index : new int[] {1, -1}) {
                assertEquals(XlsxException.Kind.SHEET_NOT_FOUND, assertThrows(XlsxException.class, () -> reader.mergedRanges(index)).kind());
            }
            reader.close();
            assertEquals(XlsxException.Kind.INVALID_STATE, assertThrows(XlsxException.class, () -> reader.mergedRanges(0)).kind());
        }
    }

    @Test
    void reportsAMissingWorksheetPartAndIgnoresChartSheets() throws IOException {
        String workbook = "<workbook xmlns=\"" + MAIN_NS + "\" xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>"
                + "<sheet name=\"Gone\" sheetId=\"1\" r:id=\"rId1\"/><sheet name=\"Chart\" sheetId=\"2\" r:id=\"rId2\"/><sheet name=\"NoRel\" sheetId=\"3\"/></sheets></workbook>";
        String rels = "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/chartsheet\" Target=\"chartsheets/sheet1.xml\"/></Relationships>";
        try (XlsxReader reader = XlsxReader.open(pkg("_rels/.rels", ROOT_RELS, "xl/workbook.xml", workbook, "xl/_rels/workbook.xml.rels", rels))) {
            assertEquals(XlsxException.Kind.MALFORMED, assertThrows(XlsxException.class, () -> reader.mergedRanges("Gone")).kind());
            assertEquals(List.of(), reader.mergedRanges("Chart"));
            assertEquals(XlsxException.Kind.MALFORMED, assertThrows(XlsxException.class, () -> reader.mergedRanges("NoRel")).kind());
        }
    }

    @Test
    void skipsTheLargeCellDataOfAWrittenSheet() throws IOException {
        byte[] xlsx = Xlsx.write(writer -> {
            Worksheet sheet = writer.addWorksheet("Data");
            sheet.mergeCells(1, 1, 1, 3);
            for (int i = 0; i < 20_000; i++) {
                sheet.beginRow().write(i).write("text </sheetData> & <mergeCell ref=\"A1:Z9\"/>").write(i * 0.5).endRow();
            }
            sheet.mergeCells(20_000, 2, 20_001, 3);
        });
        assertEquals(List.of(new MergedRange(1, 1, 1, 3), new MergedRange(20_000, 2, 20_001, 3)), merged(xlsx));
    }

    @Test
    void reportsADamagedZipEntry() throws IOException {
        byte[] damaged = sheetWithMerges("<mergeCell ref=\"A1:B2\"/>", "<sheetData/>");
        byte[] name = "xl/worksheets/sheet1.xml".getBytes(StandardCharsets.US_ASCII);
        for (int at = 0; at + name.length <= damaged.length; at++) {
            if (!java.util.Arrays.equals(damaged, at, at + name.length, name, 0, name.length)) {
                continue;
            }
            if (at >= 30 && signature(damaged, at - 30, 0x04034b50)) {
                damaged[at - 30 + 14] ^= (byte) 0xFF;
            } else if (at >= 46 && signature(damaged, at - 46, 0x02014b50)) {
                damaged[at - 46 + 16] ^= (byte) 0xFF;
            }
        }
        assertEquals(XlsxException.Kind.MALFORMED, mergedError(damaged, ReadOptions.DEFAULT).kind());
    }

    private static boolean signature(byte[] data, int at, int expected) {
        int value = (data[at] & 0xFF) | (data[at + 1] & 0xFF) << 8 | (data[at + 2] & 0xFF) << 16 | (data[at + 3] & 0xFF) << 24;
        return value == expected;
    }
}
