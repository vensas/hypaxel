package de.vensas.hypaxel;

/**
 * A range of merged cells, as read by {@link XlsxReader#mergedRanges(int)}. Its components are the
 * arguments that {@link Worksheet#mergeCells(int, int, int, int)} takes. Indexes are 0-based, so
 * A1:C2 is {@code MergedRange(0, 0, 1, 2)}.
 *
 * @param firstRow the 0-based index of the first row
 * @param firstColumn the 0-based index of the first column
 * @param lastRow the 0-based index of the last row, inclusive
 * @param lastColumn the 0-based index of the last column, inclusive
 */
public record MergedRange(int firstRow, int firstColumn, int lastRow, int lastColumn) {
}
