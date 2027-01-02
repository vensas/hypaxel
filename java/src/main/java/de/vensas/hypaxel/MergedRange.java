package de.vensas.hypaxel;

/**
 * A range of merged cells, as read by {@link XlsxReader#mergedRanges(int)}. Its components are the
 * arguments that {@link Worksheet#mergeCells(int, int, int, int)} takes.
 *
 * @param firstRow the 1-based first row
 * @param firstColumn the 1-based first column
 * @param lastRow the 1-based last row, inclusive
 * @param lastColumn the 1-based last column, inclusive
 */
public record MergedRange(int firstRow, int firstColumn, int lastRow, int lastColumn) {
}
