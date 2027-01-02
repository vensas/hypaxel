package de.vensas.hypaxel.internal;

import de.vensas.hypaxel.MergedRange;
import de.vensas.hypaxel.XlsxException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Reads the merged ranges of a worksheet part, skipping its cell data without parsing it. */
final class MergedRangeParser {
    private static final byte[] SHEET_DATA = Ascii.bytes("sheetData");
    private static final byte[] MERGE_CELLS = Ascii.bytes("mergeCells");
    private static final byte[] MERGE_CELL = Ascii.bytes("mergeCell");
    private static final byte[] REF = Ascii.bytes("ref");

    private MergedRangeParser() {
    }

    /**
     * Returns the ranges from top to bottom, then left to right; reversed ranges normalised and
     * single cells left out. More than {@code limit} ranges fail with
     * {@link XlsxException.Kind#LIMIT_EXCEEDED}.
     */
    static List<MergedRange> parse(XmlReader xml, int limit) throws IOException {
        List<MergedRange> ranges = new ArrayList<>();
        boolean inMergeCells = false;
        while (true) {
            int event = xml.next();
            if (event == XmlReader.EOF) {
                break;
            }
            if (event == XmlReader.END) {
                if (inMergeCells && xml.depth() == 1) {
                    xml.drain();
                    break;
                }
                continue;
            }
            if (event != XmlReader.START && event != XmlReader.EMPTY) {
                continue;
            }
            int level = event == XmlReader.START ? xml.depth() - 1 : xml.depth();
            if (level == 0) {
                continue;
            }
            if (level == 1 && event == XmlReader.START) {
                if (xml.nameIs(SHEET_DATA)) {
                    xml.skipToEndTag(SHEET_DATA);
                } else if (xml.nameIs(MERGE_CELLS)) {
                    inMergeCells = true;
                } else {
                    xml.skipElement();
                }
                continue;
            }
            if (level == 2 && inMergeCells && xml.nameIs(MERGE_CELL)) {
                String ref = xml.attribute(REF);
                MergedRange range = ref == null ? null : parseRange(ref);
                if (range == null) {
                    throw xml.malformed("a merged range has no valid cell range");
                }
                if (range.firstRow() != range.lastRow() || range.firstColumn() != range.lastColumn()) {
                    if (ranges.size() >= limit) {
                        throw new XlsxException(XlsxException.Kind.LIMIT_EXCEEDED, xml.part(),
                                "the worksheet has more than " + limit + " merged ranges (ReadOptions.maxMergedRanges)");
                    }
                    ranges.add(range);
                }
            }
            if (event == XmlReader.START) {
                xml.skipElement();
            }
        }
        ranges.sort(Comparator.comparingInt(MergedRange::firstRow).thenComparingInt(MergedRange::firstColumn));
        return Collections.unmodifiableList(ranges);
    }

    /**
     * Parses {@code A1:C3} or a single cell into 0-based indexes; a reversed range such as
     * {@code C3:A1} is normalised. Null if invalid.
     */
    static MergedRange parseRange(String ref) {
        String trimmed = ref.strip();
        int colon = trimmed.indexOf(':');
        long first = TableParser.parseCell(colon < 0 ? trimmed : trimmed.substring(0, colon));
        long last = colon < 0 ? first : TableParser.parseCell(trimmed.substring(colon + 1));
        if (first < 0 || last < 0) {
            return null;
        }
        int r1 = (int) (first >>> 32);
        int c1 = (int) first;
        int r2 = (int) (last >>> 32);
        int c2 = (int) last;
        return new MergedRange(Math.min(r1, r2) - 1, Math.min(c1, c2) - 1, Math.max(r1, r2) - 1, Math.max(c1, c2) - 1);
    }
}
