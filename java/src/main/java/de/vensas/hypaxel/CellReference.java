package de.vensas.hypaxel;

/**
 * A1-style references from 0-based row and column indexes, e.g. for building formulas: row 0,
 * column 0 is {@code "A1"}, and row 1,048,575, column 16,383 is {@code "XFD1048576"}.
 */
public final class CellReference {
    private CellReference() {
    }

    /**
     * Returns the column letters for a 0-based column index: 0 is {@code "A"}, 25 is {@code "Z"},
     * 26 is {@code "AA"} and 16,383 is {@code "XFD"}.
     *
     * @throws XlsxException {@link XlsxException.Kind#INVALID_ARGUMENT} unless the index is within 0..16383
     */
    public static String columnName(int column) {
        if (column < 0 || column >= XlsxWriter.MAX_COLUMNS) {
            throw new XlsxException(XlsxException.Kind.INVALID_ARGUMENT, "column index must be within 0..16383");
        }
        StringBuilder name = new StringBuilder(3);
        for (int c = column + 1; c > 0; c = (c - 1) / 26) {
            name.append((char) ('A' + (c - 1) % 26));
        }
        return name.reverse().toString();
    }

    /**
     * Returns the reference of a cell from its 0-based row and column indexes, e.g. {@code "B7"}
     * for row 6, column 1.
     *
     * @throws XlsxException {@link XlsxException.Kind#INVALID_ARGUMENT} unless the row is within
     *     0..1048575 and the column within 0..16383
     */
    public static String of(int row, int column) {
        if (row < 0 || row >= XlsxWriter.MAX_ROWS) {
            throw new XlsxException(XlsxException.Kind.INVALID_ARGUMENT, "row index must be within 0..1048575");
        }
        return columnName(column) + (row + 1);
    }

    /**
     * Returns the reference of a range from 0-based, inclusive indexes, e.g. {@code "A1:C9"} for
     * {@code range(0, 0, 8, 2)}.
     *
     * @throws XlsxException {@link XlsxException.Kind#INVALID_ARGUMENT} if an index is outside the worksheet
     */
    public static String range(int firstRow, int firstColumn, int lastRow, int lastColumn) {
        return of(firstRow, firstColumn) + ":" + of(lastRow, lastColumn);
    }
}
