package de.vensas.hypaxel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.vensas.hypaxel.XlsxException.Kind;
import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * Row and column positions are 0-based in every public API: index 0, the last valid index and the
 * first invalid one on each side, for the writer, the helpers and the reader.
 */
class ZeroBasedPositionsTest {
    private static final int LAST_ROW = XlsxWriter.MAX_ROWS - 1;
    private static final int LAST_COLUMN = XlsxWriter.MAX_COLUMNS - 1;

    private static XlsxException assertKind(Kind kind, Executable executable) {
        XlsxException e = assertThrows(XlsxException.class, executable);
        assertEquals(kind, e.kind(), e.getMessage());
        return e;
    }

    private static XlsxWriter discarding() {
        return XlsxWriter.create(OutputStream.nullOutputStream());
    }

    // ------------------------------------------------------------------ writer

    @Test
    void beginRowAtTakesIndexesFromZeroToTheLastRow() throws IOException {
        String xml = Xlsx.part(Xlsx.write(writer -> {
            Worksheet sheet = writer.addWorksheet("S");
            assertEquals(0, sheet.rowCount());
            sheet.beginRowAt(0).write("first");
            assertEquals(1, sheet.rowCount());
            assertEquals(1, sheet.columnCount());
            sheet.beginRowAt(LAST_ROW).write("last");
            assertEquals(XlsxWriter.MAX_ROWS, sheet.rowCount());
        }), "xl/worksheets/sheet1.xml");
        assertTrue(xml.contains("<row r=\"1\"><c t=\"inlineStr\"><is><t>first</t>"), xml);
        assertTrue(xml.contains("<row r=\"1048576\"><c t=\"inlineStr\"><is><t>last</t>"), xml);

        try (XlsxWriter writer = discarding()) {
            Worksheet sheet = writer.addWorksheet("S");
            XlsxException e = assertKind(Kind.ROW_OUT_OF_RANGE, () -> sheet.beginRowAt(XlsxWriter.MAX_ROWS));
            assertEquals("row index 1048576 is outside 0..1048575", e.getMessage());
            e = assertKind(Kind.ROW_OUT_OF_RANGE, () -> sheet.beginRowAt(-1));
            assertEquals("row index -1 is outside 0..1048575", e.getMessage());
            assertKind(Kind.ROW_OUT_OF_RANGE, () -> sheet.beginRowAt(Integer.MAX_VALUE));
            assertKind(Kind.ROW_OUT_OF_RANGE, () -> sheet.beginRowAt(Integer.MIN_VALUE));
            assertKind(Kind.ROW_OUT_OF_RANGE, () -> sheet.beginRowAt(Integer.MAX_VALUE, 20, StyleId.DEFAULT));
            assertKind(Kind.ROW_OUT_OF_RANGE, () -> sheet.beginRowAt(Integer.MAX_VALUE, RowOptions.DEFAULT));
            sheet.beginRowAt(2);
            e = assertKind(Kind.ROW_ORDER, () -> sheet.beginRowAt(2));
            assertEquals("rows must ascend: row index 2 follows row index 2", e.getMessage());
            assertEquals(3, sheet.rowCount());
        }
    }

    @Test
    void beginRowStartsTheRowAtRowCount() {
        String xml = Xlsx.part(Xlsx.write(writer -> {
            Worksheet sheet = writer.addWorksheet("S");
            sheet.beginRow().write("a");
            sheet.beginRowAt(sheet.rowCount()).write("b");
            sheet.beginRow(RowOptions.builder().height(20).build()).write("c");
            assertEquals(3, sheet.rowCount());
        }), "xl/worksheets/sheet1.xml");
        assertTrue(xml.contains("<row r=\"1\"><c t=\"inlineStr\"><is><t>a</t></is></c></row><row r=\"2\"><c t=\"inlineStr\"><is><t>b</t>"),
                xml);
        assertTrue(xml.contains("<row r=\"3\" ht=\"20\" customHeight=\"1\"><c t=\"inlineStr\"><is><t>c</t>"), xml);
    }

    @Test
    void mergedRangesAndAutoFiltersTakeIndexes() throws IOException {
        String xml = Xlsx.part(Xlsx.write(writer -> {
            Worksheet sheet = writer.addWorksheet("S");
            sheet.addRow("x");
            sheet.mergeCells(0, 0, 0, 1);
            sheet.mergeCells(LAST_ROW - 1, LAST_COLUMN - 1, LAST_ROW, LAST_COLUMN);
            sheet.autoFilter(2, 0, 9, 3);
        }), "xl/worksheets/sheet1.xml");
        assertTrue(xml.contains("<mergeCells count=\"2\"><mergeCell ref=\"A1:B1\"/><mergeCell ref=\"XFC1048575:XFD1048576\"/></mergeCells>"), xml);
        assertTrue(xml.contains("<autoFilter ref=\"A3:D10\"/>"), xml);

        try (XlsxWriter writer = discarding()) {
            Worksheet sheet = writer.addWorksheet("S");
            for (int[] r : new int[][] {
                {-1, 0, 1, 1}, {0, -1, 1, 1}, {0, 0, XlsxWriter.MAX_ROWS, 1}, {0, 0, 1, XlsxWriter.MAX_COLUMNS},
                {Integer.MAX_VALUE, 0, Integer.MAX_VALUE, 1}, {0, Integer.MAX_VALUE, 1, Integer.MAX_VALUE},
                {Integer.MIN_VALUE, 0, 1, 1}, {1, 0, 0, 1}, {0, 1, 1, 0},
            }) {
                assertKind(Kind.INVALID_ARGUMENT, () -> sheet.mergeCells(r[0], r[1], r[2], r[3]));
                assertKind(Kind.INVALID_ARGUMENT, () -> sheet.autoFilter(r[0], r[1], r[2], r[3]));
            }
            assertKind(Kind.INVALID_ARGUMENT, () -> sheet.mergeCells(LAST_ROW, LAST_COLUMN, LAST_ROW, LAST_COLUMN));
            sheet.autoFilter(LAST_ROW, LAST_COLUMN, LAST_ROW, LAST_COLUMN);
        }
    }

    @Test
    void tablesTakeIndexes() throws IOException {
        byte[] xlsx = Xlsx.write(writer -> {
            Worksheet sheet = writer.addWorksheet("S");
            sheet.addRow("a", "b");
            sheet.addRow(1, 2);
            sheet.addTable(ExcelTable.builder(0, 0, 1, 1).name("First").columns("a", "b").build());
            sheet.addTable(ExcelTable.builder(LAST_ROW - 1, LAST_COLUMN, LAST_ROW, LAST_COLUMN).headerRow(false).build());
        });
        Map<String, String> parts = Xlsx.parts(xlsx);
        assertTrue(parts.get("xl/tables/table1.xml").contains("ref=\"A1:B2\""), parts.get("xl/tables/table1.xml"));
        assertTrue(parts.get("xl/tables/table2.xml").contains("ref=\"XFD1048575:XFD1048576\""), parts.get("xl/tables/table2.xml"));
        try (XlsxReader reader = XlsxReader.open(xlsx)) {
            List<ExcelTable> tables = reader.tables(0);
            assertEquals(List.of(0, 0, 1, 1), List.of(tables.get(0).firstRow(), tables.get(0).firstColumn(),
                    tables.get(0).lastRow(), tables.get(0).lastColumn()));
            assertEquals(List.of(LAST_ROW - 1, LAST_COLUMN, LAST_ROW, LAST_COLUMN), List.of(tables.get(1).firstRow(),
                    tables.get(1).firstColumn(), tables.get(1).lastRow(), tables.get(1).lastColumn()));
        }

        try (XlsxWriter writer = discarding()) {
            Worksheet sheet = writer.addWorksheet("S");
            for (int[] r : new int[][] {
                {-1, 0, 1, 0}, {0, -1, 1, 0}, {0, 0, XlsxWriter.MAX_ROWS, 0}, {0, 0, 1, XlsxWriter.MAX_COLUMNS},
                {Integer.MAX_VALUE, 0, Integer.MAX_VALUE, 0}, {0, Integer.MAX_VALUE, 1, Integer.MAX_VALUE},
            }) {
                assertKind(Kind.INVALID_ARGUMENT, () -> sheet.addTable(ExcelTable.builder(r[0], r[1], r[2], r[3]).columns("a").build()));
            }
        }
        assertTrue(ExcelTable.builder(LAST_ROW, LAST_COLUMN, LAST_ROW, LAST_COLUMN).build().toString()
                .startsWith("(unnamed) XFD1048576:XFD1048576 "));
        assertTrue(ExcelTable.builder(0, 0, XlsxWriter.MAX_ROWS, 0).build().toString().startsWith("(unnamed) R0C0:R1048576C0 "));
    }

    @Test
    void columnOptionsAreKeyedByIndex() {
        SheetOptions options = SheetOptions.builder()
                .columnWidths(99, 11)
                .column(0, Column.ofWidth(10).withHidden(true))
                .column(LAST_COLUMN, Column.ofWidth(5))
                .build();
        assertEquals(List.of(0, 1, LAST_COLUMN), List.copyOf(options.columns().keySet()));
        assertEquals(10, options.columns().get(0).width());
        assertTrue(options.columns().get(0).hidden());
        String xml = Xlsx.part(Xlsx.write(writer -> writer.addWorksheet("S", options).write("x")), "xl/worksheets/sheet1.xml");
        assertTrue(xml.contains("<cols><col min=\"1\" max=\"1\" width=\"10\" customWidth=\"1\" hidden=\"1\"/>"
                + "<col min=\"2\" max=\"2\" width=\"11\" customWidth=\"1\"/>"
                + "<col min=\"16384\" max=\"16384\" width=\"5\" customWidth=\"1\"/></cols>"), xml);

        String fitted = Xlsx.part(Xlsx.write(writer -> writer.addWorksheet("S",
                SheetOptions.builder().column(1, Column.ofWidth(30)).autoFitColumns().build()).addRow("wide text in A", "b")),
                "xl/worksheets/sheet1.xml");
        assertTrue(fitted.contains("<col min=\"2\" max=\"2\" width=\"30\" customWidth=\"1\"/>"), fitted);

        assertKind(Kind.INVALID_ARGUMENT, () -> SheetOptions.builder().column(-1, Column.DEFAULT));
        assertKind(Kind.INVALID_ARGUMENT, () -> SheetOptions.builder().column(XlsxWriter.MAX_COLUMNS, Column.DEFAULT));
        assertKind(Kind.INVALID_ARGUMENT, () -> SheetOptions.builder().column(Integer.MIN_VALUE, Column.DEFAULT));
    }

    @Test
    void errorMessagesNameCellsInA1Notation() throws IOException {
        try (XlsxWriter writer = discarding()) {
            Worksheet sheet = writer.addWorksheet("S");
            sheet.beginRowAt(4).skipCells(2);
            XlsxException e = assertKind(Kind.TEXT_TOO_LONG, () -> sheet.write("x".repeat(XlsxWriter.MAX_CELL_TEXT_LENGTH + 1)));
            assertTrue(e.getMessage().startsWith("cell C5 has 32768 characters"), e.getMessage());
            sheet.skipCells(XlsxWriter.MAX_COLUMNS - 2);
            e = assertKind(Kind.TOO_MANY_COLUMNS, () -> sheet.write(1));
            assertEquals("row index 4 exceeds 16384 columns", e.getMessage());
        }
    }

    // ------------------------------------------------------------------ helpers

    @Test
    void cellReferencesTakeIndexes() {
        assertEquals("A", CellReference.columnName(0));
        assertEquals("XFD", CellReference.columnName(LAST_COLUMN));
        assertEquals("A1", CellReference.of(0, 0));
        assertEquals("XFD1048576", CellReference.of(LAST_ROW, LAST_COLUMN));
        assertEquals("A1:XFD1048576", CellReference.range(0, 0, LAST_ROW, LAST_COLUMN));
        for (Executable invalid : List.<Executable>of(
                () -> CellReference.columnName(-1),
                () -> CellReference.columnName(XlsxWriter.MAX_COLUMNS),
                () -> CellReference.columnName(Integer.MIN_VALUE),
                () -> CellReference.of(-1, 0),
                () -> CellReference.of(XlsxWriter.MAX_ROWS, 0),
                () -> CellReference.of(Integer.MAX_VALUE, 0),
                () -> CellReference.of(0, XlsxWriter.MAX_COLUMNS),
                () -> CellReference.range(0, 0, XlsxWriter.MAX_ROWS, 0))) {
            assertKind(Kind.INVALID_ARGUMENT, invalid);
        }
    }

    // ------------------------------------------------------------------ reader

    @Test
    void readerReportsIndexes() throws IOException {
        byte[] xlsx = Xlsx.write(writer -> {
            Worksheet sheet = writer.addWorksheet("S", SheetOptions.builder()
                    .column(0, Column.ofWidth(12))
                    .column(LAST_COLUMN, Column.DEFAULT.withHidden(true))
                    .build());
            sheet.addRow("a", "b");
            sheet.mergeCells(0, 0, 0, 1);
            sheet.mergeCells(LAST_ROW - 1, LAST_COLUMN - 1, LAST_ROW, LAST_COLUMN);
            sheet.beginRowAt(LAST_ROW).write("last");
        });
        try (XlsxReader reader = XlsxReader.open(xlsx)) {
            assertEquals(List.of(new MergedRange(0, 0, 0, 1), new MergedRange(LAST_ROW - 1, LAST_COLUMN - 1, LAST_ROW, LAST_COLUMN)),
                    reader.mergedRanges(0));
            try (SheetReader rows = reader.worksheet(0)) {
                assertEquals(List.of(new ColumnWidth(0, 0, OptionalDouble.of(12), false),
                        new ColumnWidth(LAST_COLUMN, LAST_COLUMN, OptionalDouble.of(9.140625), true)), rows.columnWidths());
                assertEquals(OptionalDouble.of(12), rows.columnWidth(0));
                assertEquals(OptionalDouble.empty(), rows.columnWidth(1));
                assertEquals(OptionalDouble.empty(), rows.columnWidth(-1));
                assertEquals(OptionalDouble.empty(), rows.columnWidth(XlsxWriter.MAX_COLUMNS));
                assertFalse(rows.columnHidden(0));
                assertTrue(rows.columnHidden(LAST_COLUMN));
                assertFalse(rows.columnHidden(XlsxWriter.MAX_COLUMNS));
                assertTrue(rows.columnVisible(0));
                assertFalse(rows.columnVisible(LAST_COLUMN));
                assertTrue(rows.columnVisible(XlsxWriter.MAX_COLUMNS));

                Row first = rows.nextRow();
                assertEquals(0, first.index());
                assertEquals("0: [a, b]", first.toString());
                Row last = rows.nextRow();
                assertEquals(LAST_ROW, last.index());
                assertEquals("last", last.getString(0));
            }
        }
    }
}
