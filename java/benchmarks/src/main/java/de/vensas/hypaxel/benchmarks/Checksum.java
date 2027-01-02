package de.vensas.hypaxel.benchmarks;

import java.util.Locale;

/**
 * What every reader must agree on: the number of cells with a value, the sum of all numbers
 * (dates as their serial), the total length of all text and the number of TRUE values, plus the
 * number of merged ranges and a sum over their bounds where a reader reads them.
 */
final class Checksum {
    private long cells;
    private double numbers;
    private long textLength;
    private long trues;
    private long mergedRanges;
    private long mergedSum;

    void number(double value) {
        cells++;
        numbers += value;
    }

    void string(String value) {
        cells++;
        textLength += value.length();
    }

    void bool(boolean value) {
        cells++;
        if (value) {
            trues++;
        }
    }

    void merged(int firstRow, int firstColumn, int lastRow, int lastColumn) {
        mergedRanges++;
        mergedSum += firstRow + 7L * firstColumn + 31L * lastRow + 127L * lastColumn;
    }

    @Override
    public String toString() {
        String values = String.format(Locale.ROOT, "cells=%d sum=%.6f text=%d true=%d", cells, numbers, textLength, trues);
        return mergedRanges == 0 ? values : values + " merged=" + mergedRanges + " merged_sum=" + mergedSum;
    }
}
