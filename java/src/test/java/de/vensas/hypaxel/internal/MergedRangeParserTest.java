package de.vensas.hypaxel.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.vensas.hypaxel.MergedRange;
import de.vensas.hypaxel.XlsxException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class MergedRangeParserTest {
    private static final String MAIN_NS = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";

    /** Delivers at most {@code chunk} bytes per read, so that tokens straddle buffer refills. */
    private static ByteInput chunked(byte[] data, int chunk) {
        return new ByteInput() {
            private int at;

            @Override
            public int read(byte[] buffer, int offset, int length) {
                if (at == data.length) {
                    return -1;
                }
                int n = Math.min(Math.min(length, chunk), data.length - at);
                System.arraycopy(data, at, buffer, offset, n);
                at += n;
                return n;
            }

            @Override
            public void close() {
            }
        };
    }

    private static List<MergedRange> parse(String xml, int chunk) throws IOException {
        byte[] data = xml.getBytes(StandardCharsets.UTF_8);
        return MergedRangeParser.parse(new XmlReader(chunked(data, chunk), "test.xml", Math.max(chunk, 16), XmlReader.MAX_TOKEN), 1 << 30);
    }

    @Test
    void findsTheEndOfSheetDataAcrossBufferBoundaries() throws IOException {
        String tricky = "<row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>sheetData &lt;/sheetData&gt;</t></is></c></row>"
                + "<!-- </sheetData> --><row><c><v><![CDATA[</sheetData><mergeCell ref=\"Z1:Z2\"/>]]></v></c></row>"
                + "<?pi </x:sheetData>?><sheetDataX/><row/></sheetDataX><x:sheetDatum/></x:sheetDat></sheetDataY ></a</sheetData</b>";
        String xml = "<?xml version=\"1.0\"?><x:worksheet xmlns:x=\"" + MAIN_NS + "\"><x:dimension ref=\"A1\"/><x:sheetData>" + tricky + tricky
                + "</x:sheetData ><x:mergeCells><x:mergeCell ref=\"B2:C3\"/></x:mergeCells><x:extLst><x:ext/></x:extLst></x:worksheet>";
        List<MergedRange> expected = List.of(new MergedRange(2, 2, 3, 3));
        for (int chunk = 1; chunk <= 96; chunk++) {
            assertEquals(expected, parse(xml, chunk), "chunk " + chunk);
        }
        String plain = xml.replace("x:", "").replace("xmlns:x", "xmlns");
        assertEquals(expected, parse(plain, 16));
        assertEquals(expected, parse(xml.replace("</x:sheetData >", "</:sheetData>"), 16));
    }

    @Test
    void theSheetDataSkipStaysLinearOnCraftedInput() throws IOException {
        String[][] cases = {
            {"text", "a".repeat(300_000), ""},
            {"rare bytes", "D!?".repeat(100_000), ""},
            {"end tags without '>'", "</sheetData".repeat(30_000), ""},
            {"prefixes", "</x:" + "sheetData:".repeat(30_000), ""},
            {"end tags with space", "</sheetData ".repeat(30_000), ""},
            {"processing instructions", "", "<?a?>".repeat(400_000)},
            {"comments", "", "<!---->".repeat(300_000)},
            {"CDATA", "", "<![CDATA[]]>".repeat(200_000)},
            {"start tags", "", "<a>".repeat(300_000)},
            {"other end tags", "", "</a>".repeat(300_000)},
            {"mixed", "", "<?a?>D<!---->sheetData<![CDATA[]]>!?</sheetDat></x:sheetData:>".repeat(50_000)},
        };
        for (String[] c : cases) {
            String xml = "<worksheet><sheetData><row><c t=\"inlineStr\"><is><t>" + c[1] + "</t></is></c></row>" + c[2]
                    + "</sheetData><mergeCells><mergeCell ref=\"A1:B1\"/></mergeCells></worksheet>";
            byte[] data = xml.getBytes(StandardCharsets.UTF_8);
            XmlReader reader = new XmlReader(ByteInput.of(data), "test.xml");
            assertEquals(List.of(new MergedRange(1, 1, 1, 2)), MergedRangeParser.parse(reader, 1 << 30), c[0]);
            assertTrue(reader.skipScanned > 0 && reader.skipScanned <= 3L * data.length,
                    c[0] + ": the skip looked at " + reader.skipScanned + " bytes of " + data.length);
        }
    }

    @Test
    void rejectsBrokenSheetData() {
        String[][] cases = {
            {"<sheetData><row>", "end of XML"},
            {"<sheetData><!-- open", "end of XML"},
            {"<sheetData></sheetData", "end of XML"},
            {"<sheetData><", "end of XML"},
            {"<sheetData><!DOCTYPE x></sheetData>", "document type"},
            {"<sheetData><!ELEMENT x></sheetData>", "markup declaration"},
            {"<sheetData></sheetData></worksheet></worksheet>", "unbalanced"},
        };
        for (String[] c : cases) {
            XlsxException e = assertThrows(XlsxException.class, () -> parse("<worksheet>" + c[0], 64), c[0]);
            assertEquals(XlsxException.Kind.MALFORMED, e.kind(), c[0]);
            assertTrue(e.getMessage().contains(c[1]), c[0] + ": " + e.getMessage());
        }
    }

    private static String outcome(String xml, int chunk) {
        try {
            return parse(xml, chunk).toString();
        } catch (XlsxException e) {
            return e.kind() + ": " + e.getMessage();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void theSkipGivesTheSameResultForEveryBufferSize() {
        String[] pieces = {"<", "</", "sheetData", "x:", ":", ">", " ", "<!--", "-->", "<?", "?>", "<![CDATA[", "]]>", "D", "!", "?", "a",
            "<row>", "</row>", "</sheetData>", "</x:sheetData >", "<!x>"};
        java.util.Random random = new java.util.Random(88);
        for (int n = 0; n < 3_000; n++) {
            StringBuilder body = new StringBuilder();
            for (int i = random.nextInt(24); i > 0; i--) {
                body.append(pieces[random.nextInt(pieces.length)]);
            }
            String xml = "<worksheet><sheetData>" + body + "</sheetData><mergeCells><mergeCell ref=\"B2:A1\"/></mergeCells></worksheet>";
            String whole = outcome(xml, xml.length() + 1);
            for (int chunk : new int[] {1, 2, 3, 5, 8, 13}) {
                assertEquals(whole, outcome(xml, chunk), xml + " in chunks of " + chunk);
            }
        }
    }

    @Test
    void theSkipKeepsTheTokenLimit() {
        String xml = "<worksheet><sheetData></sheetData" + " ".repeat(200_000) + "></worksheet>";
        XmlReader reader = new XmlReader(ByteInput.of(xml.getBytes(StandardCharsets.UTF_8)), "test.xml", 1024, 65_536);
        XlsxException e = assertThrows(XlsxException.class, () -> MergedRangeParser.parse(reader, 1 << 30));
        assertEquals(XlsxException.Kind.LIMIT_EXCEEDED, e.kind());
    }
}
