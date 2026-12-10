package de.vensas.hypaxel.internal;

import de.vensas.hypaxel.XlsxException;
import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Minimal pull parser for the XML that spreadsheet packages contain, working on UTF-8 bytes.
 *
 * <p>It handles elements, attributes, text, CDATA, comments and processing instructions, and
 * ignores namespaces by matching local names. Document type declarations are rejected, so entity
 * expansion attacks are impossible. Every token must fit into a bounded buffer.
 *
 * <p>Token positions ({@link #nameStart}, {@link #textStart}, ...) index into {@link #buffer()}
 * and are valid until the next call that reads input.
 */
public final class XmlReader {
    public static final int EOF = 0;
    public static final int START = 1;
    public static final int EMPTY = 2;
    public static final int END = 3;
    public static final int TEXT = 4;
    public static final int CDATA = 5;

    /** Default largest single token (a tag or a run of text). Excel limits cell text to 32,767 characters. */
    public static final int MAX_TOKEN = 16 * 1024 * 1024;
    /** Smallest token limit: the initial buffer, which holds any cell text Excel writes plus lookahead. */
    static final int INITIAL_BUFFER = 64 * 1024;

    private static final byte[] COMMENT_END = {'-', '-', '>'};
    private static final byte[] PI_END = {'?', '>'};
    private static final byte[] CDATA_END = {']', ']', '>'};
    private static final byte[] XMLNS = {'x', 'm', 'l', 'n', 's'};

    private final ByteInput input;
    private final String part;
    private final int maxToken;
    private byte[] buf;
    private int pos;
    private int end;
    private boolean eof;
    private int depth;
    private boolean started;

    /** Local name of the current start, empty or end tag. */
    public int nameStart;
    public int nameEnd;
    /** Text or CDATA content of the current token, or the raw text found by {@link #tryRawText()}. */
    public int textStart;
    public int textEnd;
    /** The attribute found by {@link #nextAttribute()}: local name and raw value. */
    public int attrNameStart;
    public int attrNameEnd;
    public int valueStart;
    public int valueEnd;
    private int attrsStart;
    private int attrsEnd;
    private int attrPos;

    public XmlReader(ByteInput input, String part) {
        this(input, part, INITIAL_BUFFER, MAX_TOKEN);
    }

    /** A reader whose tokens may hold up to {@code maxToken} bytes; values below 64 KiB count as 64 KiB. */
    public XmlReader(ByteInput input, String part, int maxToken) {
        this(input, part, INITIAL_BUFFER, maxToken);
    }

    XmlReader(ByteInput input, String part, int bufferSize, int maxToken) {
        this.input = input;
        this.part = part;
        this.maxToken = Math.max(Math.min(maxToken, Integer.MAX_VALUE - 8), Math.max(INITIAL_BUFFER, bufferSize));
        this.buf = new byte[bufferSize];
    }

    public String part() {
        return part;
    }

    public byte[] buffer() {
        return buf;
    }

    public int depth() {
        return depth;
    }

    /**
     * Reads the rest of the input without parsing it, so that the input can verify what it
     * delivers (for a ZIP entry, its size and CRC-32).
     */
    public void drain() throws IOException {
        pos = end;
        while (!eof) {
            if (input.read(buf, 0, buf.length) <= 0) {
                eof = true;
            }
        }
    }

    /** Releases the underlying input. */
    public void close() {
        input.close();
        eof = true;
        pos = end;
    }

    public XlsxException malformed(String message) {
        return new XlsxException(XlsxException.Kind.MALFORMED, part, message);
    }

    private XlsxException unexpectedEof() {
        return malformed("unexpected end of XML");
    }

    /** Reads more input, keeping {@code pos..end}. Returns false at the end of input. */
    private boolean fill() throws IOException {
        if (eof) {
            return false;
        }
        if (pos > 0) {
            System.arraycopy(buf, pos, buf, 0, end - pos);
            end -= pos;
            pos = 0;
        }
        if (end == buf.length) {
            if (buf.length >= maxToken) {
                throw new XlsxException(XlsxException.Kind.LIMIT_EXCEEDED, part,
                        "an XML token is larger than " + maxToken + " bytes (ReadOptions.maxTokenBytes)");
            }
            buf = Arrays.copyOf(buf, (int) Math.min(buf.length * 2L, maxToken));
        }
        int n = input.read(buf, end, buf.length - end);
        if (n <= 0) {
            eof = true;
            return false;
        }
        end += n;
        return true;
    }

    /** Ensures that at least {@code n} bytes are buffered after {@code pos}. */
    private boolean need(int n) throws IOException {
        while (end - pos < n) {
            if (!fill()) {
                return false;
            }
        }
        return true;
    }

    /** Finds {@code b} at or after {@code pos + from}, reading more input as needed; returns the offset from {@code pos} or -1. */
    private int find(byte b, int from) throws IOException {
        while (true) {
            byte[] buf = this.buf;
            for (int i = pos + from, end = this.end; i < end; i++) {
                if (buf[i] == b) {
                    return i - pos;
                }
            }
            from = Math.max(from, end - pos);
            if (!fill()) {
                return -1;
            }
        }
    }

    private int find(byte[] needle, int from) throws IOException {
        while (true) {
            int last = end - needle.length;
            outer:
            for (int i = pos + from; i <= last; i++) {
                for (int j = 0; j < needle.length; j++) {
                    if (buf[i + j] != needle[j]) {
                        continue outer;
                    }
                }
                return i - pos;
            }
            from = Math.max(from, end - pos - needle.length + 1);
            if (!fill()) {
                return -1;
            }
        }
    }

    /** Finds the {@code >} that closes a start tag, skipping {@code >} inside quoted attribute values. */
    private int findTagEnd() throws IOException {
        int at = 1;
        byte quote = 0;
        while (true) {
            byte[] buf = this.buf;
            int i = pos + at;
            int end = this.end;
            while (i < end) {
                byte b = buf[i];
                if (quote != 0) {
                    if (b == quote) {
                        quote = 0;
                    }
                } else if (b == '>') {
                    return i - pos;
                } else if (b == '"' || b == '\'') {
                    quote = b;
                }
                i++;
            }
            at = i - pos;
            if (!fill()) {
                return -1;
            }
        }
    }

    private static boolean isWhitespace(byte b) {
        return b == ' ' || b == '\n' || b == '\r' || b == '\t' || b == '\f';
    }

    private boolean startsWith(String prefix) {
        if (end - pos < prefix.length()) {
            return false;
        }
        for (int i = 0; i < prefix.length(); i++) {
            if (buf[pos + i] != prefix.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** Skips a UTF-8 byte order mark and rejects UTF-16, which spreadsheet producers do not use. */
    private void checkEncoding() throws IOException {
        started = true;
        need(3);
        int n = end - pos;
        if (n >= 3 && buf[pos] == (byte) 0xEF && buf[pos + 1] == (byte) 0xBB && buf[pos + 2] == (byte) 0xBF) {
            pos += 3;
        } else if (n >= 2 && ((buf[pos] == (byte) 0xFF && buf[pos + 1] == (byte) 0xFE) || (buf[pos] == (byte) 0xFE && buf[pos + 1] == (byte) 0xFF))) {
            throw new XlsxException(XlsxException.Kind.UNSUPPORTED, part, "the part is encoded as UTF-16");
        }
    }

    private void setLocalName(int start, int end) {
        int i = end - 1;
        while (i >= start && buf[i] != ':') {
            i--;
        }
        nameStart = i + 1;
        nameEnd = end;
    }

    /** Reads the next token and returns its type. */
    public int next() throws IOException {
        if (!started) {
            checkEncoding();
        }
        while (true) {
            if (pos == end && !fill()) {
                if (depth > 0) {
                    throw unexpectedEof();
                }
                return EOF;
            }

            if (buf[pos] != '<') {
                int length = find((byte) '<', 0);
                if (length < 0) {
                    length = end - pos;
                }
                textStart = pos;
                textEnd = pos + length;
                pos += length;
                return TEXT;
            }

            if (!need(2)) {
                throw unexpectedEof();
            }
            byte second = buf[pos + 1];
            if (second == '/') {
                int close = find((byte) '>', 2);
                if (close < 0) {
                    throw unexpectedEof();
                }
                int begin = pos;
                pos += close + 1;
                if (depth == 0) {
                    throw malformed("unbalanced end tag");
                }
                depth--;
                int nameEnd = begin + close;
                while (nameEnd > begin + 2 && isWhitespace(buf[nameEnd - 1])) {
                    nameEnd--;
                }
                setLocalName(begin + 2, nameEnd);
                return END;
            } else if (second == '?') {
                int close = find(PI_END, 2);
                if (close < 0) {
                    throw unexpectedEof();
                }
                pos += close + 2;
            } else if (second == '!') {
                need(9);
                if (startsWith("<!--")) {
                    int close = find(COMMENT_END, 4);
                    if (close < 0) {
                        throw unexpectedEof();
                    }
                    pos += close + 3;
                } else if (startsWith("<![CDATA[")) {
                    int close = find(CDATA_END, 9);
                    if (close < 0) {
                        throw unexpectedEof();
                    }
                    int begin = pos;
                    pos += close + 3;
                    textStart = begin + 9;
                    textEnd = begin + close;
                    return CDATA;
                } else if (startsWith("<!DOCTYPE")) {
                    throw malformed("document type declarations are not allowed");
                } else {
                    throw malformed("unexpected markup declaration");
                }
            } else {
                int close = findTagEnd();
                if (close < 0) {
                    throw unexpectedEof();
                }
                int begin = pos;
                pos += close + 1;
                int innerStart = begin + 1;
                int innerEnd = begin + close;
                boolean empty = innerEnd > innerStart && buf[innerEnd - 1] == '/';
                if (empty) {
                    innerEnd--;
                }
                int nameEnd = innerStart;
                while (nameEnd < innerEnd && !isWhitespace(buf[nameEnd])) {
                    nameEnd++;
                }
                if (nameEnd == innerStart) {
                    throw malformed("an element has no name");
                }
                setLocalName(innerStart, nameEnd);
                attrsStart = nameEnd;
                attrPos = nameEnd;
                attrsEnd = innerEnd;
                if (empty) {
                    return EMPTY;
                }
                depth++;
                return START;
            }
        }
    }

    /** True if the current tag's local name equals {@code name}. */
    public boolean nameIs(byte[] name) {
        return equal(nameStart, nameEnd, name);
    }

    /** True if the current attribute's local name equals {@code name}. */
    public boolean attributeIs(byte[] name) {
        return equal(attrNameStart, attrNameEnd, name);
    }

    private boolean equal(int start, int end, byte[] expected) {
        if (end - start != expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (buf[start + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Advances to the next attribute of the current start or empty tag, skipping namespace
     * declarations. Returns false when there are no more.
     */
    public boolean nextAttribute() {
        while (true) {
            int i = attrPos;
            int end = attrsEnd;
            while (i < end && isWhitespace(buf[i])) {
                i++;
            }
            if (i >= end) {
                attrPos = end;
                return false;
            }
            int nameStart = i;
            while (i < end && buf[i] != '=') {
                i++;
            }
            if (i >= end) {
                attrPos = end;
                return false;
            }
            int nameEnd = i;
            while (nameEnd > nameStart && isWhitespace(buf[nameEnd - 1])) {
                nameEnd--;
            }
            i++;
            while (i < end && isWhitespace(buf[i])) {
                i++;
            }
            if (i >= end || (buf[i] != '"' && buf[i] != '\'')) {
                attrPos = end;
                return false;
            }
            byte quote = buf[i];
            int valueStart = ++i;
            while (i < end && buf[i] != quote) {
                i++;
            }
            if (i >= end) {
                attrPos = end;
                return false;
            }
            attrPos = i + 1;
            boolean namespace = (nameEnd - nameStart == 5 && equal(nameStart, nameEnd, XMLNS))
                    || (nameEnd - nameStart >= 6 && equal(nameStart, nameStart + 5, XMLNS) && buf[nameStart + 5] == ':');
            if (namespace) {
                continue;
            }
            int local = nameEnd - 1;
            while (local >= nameStart && buf[local] != ':') {
                local--;
            }
            attrNameStart = local + 1;
            attrNameEnd = nameEnd;
            this.valueStart = valueStart;
            this.valueEnd = i;
            return true;
        }
    }

    /**
     * Finds an attribute of the current tag by local name and returns its decoded value, or null.
     * Resets the attribute cursor of {@link #nextAttribute()}.
     */
    public String attribute(byte[] name) {
        return attribute(name, false);
    }

    /** Like {@link #attribute(byte[])}; with {@code excelEscapes}, {@code _xHHHH_} escapes are decoded as well. */
    public String attribute(byte[] name, boolean excelEscapes) {
        int saved = attrPos;
        attrPos = attrsStart;
        try {
            while (nextAttribute()) {
                if (attributeIs(name)) {
                    ByteBuilder out = new ByteBuilder(valueEnd - valueStart);
                    if (XmlText.decode(out, buf, valueStart, valueEnd, true, excelEscapes) != null) {
                        return null;
                    }
                    return out.toString();
                }
            }
            return null;
        } finally {
            attrPos = saved;
        }
    }

    /**
     * For an element whose start tag was just read: if its content is plain text followed by an
     * end tag, consumes both, sets {@link #textStart} and {@link #textEnd} to the raw (undecoded)
     * text and returns true. Otherwise consumes nothing and returns false.
     */
    public boolean tryRawText() throws IOException {
        int lt = find((byte) '<', 0);
        if (lt < 0) {
            return false;
        }
        if (!need(lt + 2) || buf[pos + lt + 1] != '/') {
            return false;
        }
        int gt = find((byte) '>', lt + 2);
        if (gt < 0) {
            return false;
        }
        textStart = pos;
        textEnd = pos + lt;
        pos += gt + 1;
        depth--;
        return true;
    }

    /** {@link #scanCell()}: no cell of a common shape at the current position; nothing was consumed. */
    public static final int CELL_NONE = 0;
    /** {@link #scanCell()}: a cell without content, {@code <c .../>} or {@code <c ...></c>}. */
    public static final int CELL_EMPTY = 1;
    /** {@link #scanCell()}: {@code <c ...><v>raw</v></c>}. */
    public static final int CELL_VALUE = 2;
    /** {@link #scanCell()}: {@code <c ...><is><t>raw</t></is></c>}. */
    public static final int CELL_INLINE = 3;

    private static final int CELL_LOOKAHEAD = 1024;
    private static final byte[] END_V_C = Ascii.bytes("</v></c>");
    private static final byte[] END_T_IS_C = Ascii.bytes("</t></is></c>");

    /** Attribute values of the cell found by {@link #scanCell()}; a start of -1 means the attribute is absent. */
    public int cellRefStart;
    public int cellRefEnd;
    public int cellTypeStart;
    public int cellTypeEnd;
    public int cellStyleStart;
    public int cellStyleEnd;

    private boolean matches(int at, byte[] expected) {
        if (at + expected.length > end) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (buf[at + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Fast path for the cell shapes that nearly all producers write. If a complete, unprefixed
     * cell of one of these shapes lies at the current position, consumes it, sets the
     * {@code cell*} attribute ranges and {@link #textStart}/{@link #textEnd} to the raw value, and
     * returns its shape. Otherwise consumes nothing and returns {@link #CELL_NONE}, and the caller
     * falls back to {@link #next()}. Positions are valid until the next call that reads input.
     */
    public int scanCell() throws IOException {
        while (end - pos < CELL_LOOKAHEAD && fill()) {
            // Keep a whole cell in the buffer so that it can be matched in one pass.
        }
        byte[] b = buf;
        int e = end;
        int i = pos + 2;
        if (i >= e || b[pos] != '<' || b[pos + 1] != 'c') {
            return CELL_NONE;
        }
        byte c = b[i];
        if (c != ' ' && c != '>' && c != '/') {
            return CELL_NONE;
        }
        cellRefStart = -1;
        cellTypeStart = -1;
        cellStyleStart = -1;
        while (true) {
            if (i >= e) {
                return CELL_NONE;
            }
            c = b[i];
            if (c == ' ') {
                i++;
                continue;
            }
            if (c == '>') {
                i++;
                break;
            }
            if (c == '/') {
                if (i + 1 < e && b[i + 1] == '>') {
                    pos = i + 2;
                    return CELL_EMPTY;
                }
                return CELL_NONE;
            }
            int nameStart = i;
            while (i < e && (c = b[i]) != '=') {
                if (c == ':' || c == '>' || c == '/' || isWhitespace(c)) {
                    return CELL_NONE;
                }
                i++;
            }
            int nameLength = i - nameStart;
            if (++i >= e) {
                return CELL_NONE;
            }
            byte quote = b[i];
            if (quote != '"' && quote != '\'') {
                return CELL_NONE;
            }
            int valueStart = ++i;
            while (i < e && b[i] != quote) {
                i++;
            }
            if (i >= e) {
                return CELL_NONE;
            }
            if (nameLength == 1) {
                byte name = b[nameStart];
                if (name == 'r') {
                    cellRefStart = valueStart;
                    cellRefEnd = i;
                } else if (name == 't') {
                    cellTypeStart = valueStart;
                    cellTypeEnd = i;
                } else if (name == 's') {
                    cellStyleStart = valueStart;
                    cellStyleEnd = i;
                }
            }
            i++;
        }
        if (i + 4 > e || b[i] != '<') {
            return CELL_NONE;
        }
        byte second = b[i + 1];
        if (second == 'v' && b[i + 2] == '>') {
            int start = i + 3;
            int j = start;
            while (j < e && b[j] != '<') {
                j++;
            }
            if (!matches(j, END_V_C)) {
                return CELL_NONE;
            }
            textStart = start;
            textEnd = j;
            pos = j + END_V_C.length;
            return CELL_VALUE;
        }
        if (second == '/' && b[i + 2] == 'c' && b[i + 3] == '>') {
            pos = i + 4;
            return CELL_EMPTY;
        }
        if (second == 'i' && i + 6 < e && b[i + 2] == 's' && b[i + 3] == '>') {
            int j = scanText(i + 4, END_T_IS_C);
            if (j < 0) {
                return CELL_NONE;
            }
            pos = j;
            return CELL_INLINE;
        }
        return CELL_NONE;
    }

    /**
     * Matches {@code <t>raw} or {@code <t attributes>raw} at {@code at}, followed by
     * {@code close}. On success sets {@link #textStart}/{@link #textEnd} to the raw text and
     * returns the position after {@code close}; otherwise returns -1.
     */
    private int scanText(int at, byte[] close) {
        byte[] b = buf;
        int e = end;
        if (at + 2 >= e || b[at] != '<' || b[at + 1] != 't') {
            return -1;
        }
        int j = at + 2;
        if (b[j] == ' ') {
            byte quote = 0;
            while (j < e && (quote != 0 || b[j] != '>')) {
                byte x = b[j];
                if (quote != 0) {
                    if (x == quote) {
                        quote = 0;
                    }
                } else if (x == '"' || x == '\'') {
                    quote = x;
                }
                j++;
            }
            if (j >= e || b[j - 1] == '/') {
                return -1;
            }
        } else if (b[j] != '>') {
            return -1;
        }
        int start = ++j;
        while (j < e && b[j] != '<') {
            j++;
        }
        if (!matches(j, close)) {
            return -1;
        }
        textStart = start;
        textEnd = j;
        return j + close.length;
    }

    private static final byte[] SI_OPEN = Ascii.bytes("<si>");
    private static final byte[] END_T_SI = Ascii.bytes("</t></si>");

    /**
     * Fast path for shared string items: if {@code <si><t>raw</t></si>} (unprefixed, optionally
     * with attributes on {@code t}) lies at the current position, consumes it, sets
     * {@link #textStart}/{@link #textEnd} to the raw text and returns true. Otherwise consumes
     * nothing and returns false.
     */
    public boolean scanSharedString() throws IOException {
        while (end - pos < CELL_LOOKAHEAD && fill()) {
            // Keep a whole item in the buffer so that it can be matched in one pass.
        }
        if (!matches(pos, SI_OPEN)) {
            return false;
        }
        int j = scanText(pos + SI_OPEN.length, END_T_SI);
        if (j < 0) {
            return false;
        }
        pos = j;
        return true;
    }

    /** Skips the rest of the element whose start tag was just read. */
    public void skipElement() throws IOException {
        int target = depth - 1;
        while (true) {
            if (next() == END && depth == target) {
                return;
            }
        }
    }

    /** Bytes looked at by {@link #skipToEndTag(byte[])}, so that tests can show the skip stays linear. */
    long skipScanned;

    private static final VarHandle LONGS = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    private static final long ONES = 0x0101010101010101L;
    private static final long HIGHS = 0x8080808080808080L;
    private static final long BANGS = ONES * '!';
    private static final long QUESTIONS = ONES * '?';

    /**
     * Skips the rest of the element whose start tag was just read, up to and including its end tag
     * {@code </local>} with any prefix, without tokenizing the content. The element must not contain
     * another element of the same local name.
     *
     * <p>Well-formed XML has no {@code <} in text or attribute values, so outside comments, CDATA
     * sections and processing instructions the first matching end tag closes the element; those
     * three are stepped over, since their content may hold the end tag literally.
     *
     * <p>Cell data has a {@code <} every few bytes, so instead of stopping at each one the scan
     * looks eight bytes at a time for bytes that are rare in it: the name's first uppercase letter
     * (the {@code D} of {@code sheetData}) and the {@code !} and {@code ?} that open markup. Only
     * there does it look back for the {@code </} of a candidate end tag. Every search resumes where
     * it stopped, so the skip looks at each byte about twice, also on crafted input, and holds no
     * more than one token.
     */
    public void skipToEndTag(byte[] local) throws IOException {
        int key = 0;
        while (key < local.length && (local[key] < 'A' || local[key] > 'Z')) {
            key++;
        }
        if (key == local.length) {
            key = 0;
        }
        byte keyByte = local[key];
        long keys = ONES * (keyByte & 0xFF);
        // Positions in buf, shifted whenever reading more input moves the buffer: scan is where the
        // search for rare bytes resumes, ltScanned where the backward search for '<' stopped, lt the
        // last '<' before ltScanned, and deadLt a '<' whose candidate end tag already failed.
        int scan = pos;
        int ltScanned = pos;
        int lt = -1;
        int deadLt = -1;
        while (true) {
            int hit = indexOfRare(buf, scan, end, keyByte, keys);
            if (hit < 0) {
                skipScanned += Math.max(0, end - scan);
                for (int j = end - 1; j >= ltScanned; j--) {
                    if (buf[j] == '<') {
                        lt = j;
                        break;
                    }
                }
                skipScanned += Math.max(0, end - ltScanned);
                // Keep what the next input may complete: part of the name, a '<' before markup, an open "</".
                int keep = Math.max(pos, end - Math.max(key, 1));
                if (lt >= 0 && lt != deadLt && (lt == end - 1 || buf[lt + 1] == '/')) {
                    keep = Math.min(keep, lt);
                }
                int searched = end;
                pos = keep;
                if (!fill()) {
                    throw unexpectedEof();
                }
                int shift = keep - pos;
                scan = Math.max(scan, searched) - shift;
                ltScanned = searched - shift;
                lt = lt >= keep ? lt - shift : -1;
                deadLt = deadLt >= keep ? deadLt - shift : -1;
                continue;
            }
            skipScanned += hit + 1 - scan;
            scan = hit + 1;
            if (buf[hit] != keyByte) {
                if (hit > pos && buf[hit - 1] == '<') {
                    pos = hit - 1;
                    skipScanned += skipMarkup();
                    scan = pos;
                    ltScanned = pos;
                    lt = -1;
                    deadLt = -1;
                }
                continue;
            }
            int nameStart = hit - key;
            if (nameStart < pos + 2) {
                continue;
            }
            if (ltScanned < nameStart) {
                for (int j = nameStart - 1; j >= ltScanned; j--) {
                    if (buf[j] == '<') {
                        lt = j;
                        break;
                    }
                }
                skipScanned += nameStart - ltScanned;
                ltScanned = nameStart;
            }
            if (lt < 0 || lt == deadLt || lt + 2 > nameStart || buf[lt + 1] != '/') {
                continue;
            }
            if (lt + 2 < nameStart) {
                if (buf[nameStart - 1] != ':') {
                    continue;
                }
                // A later name after the same '<' would have this prefix's ':' in its own prefix.
                deadLt = lt;
                if (!isPrefix(lt + 2, nameStart - 1)) {
                    continue;
                }
            }
            // Only the candidate end tag matters now; drop what lies before it.
            pos = lt;
            int at = nameStart + local.length - lt;
            boolean more = need(at + 1);
            int shift = lt - pos;
            scan -= shift;
            ltScanned -= shift;
            lt = pos;
            deadLt = deadLt >= 0 ? deadLt - shift : -1;
            nameStart -= shift;
            if (!more) {
                throw unexpectedEof();
            }
            if (!equal(nameStart, nameStart + local.length, local)) {
                continue;
            }
            while (isWhitespace(buf[pos + at])) {
                at++;
                skipScanned++;
                int before = pos;
                more = need(at + 1);
                shift = before - pos;
                scan -= shift;
                ltScanned -= shift;
                lt = pos;
                deadLt = deadLt >= 0 ? deadLt - shift : -1;
                if (!more) {
                    throw unexpectedEof();
                }
            }
            if (buf[pos + at] == '>') {
                pos += at + 1;
                depth--;
                return;
            }
        }
    }

    /** Returns the position of the first {@code key}, {@code !} or {@code ?} in {@code b[from..to)}, or -1. */
    private static int indexOfRare(byte[] b, int from, int to, byte key, long keys) {
        int i = from;
        for (; i + 8 <= to; i += 8) {
            long word = (long) LONGS.get(b, i);
            long found = zeroBytes(word ^ keys) | zeroBytes(word ^ BANGS) | zeroBytes(word ^ QUESTIONS);
            if (found != 0) {
                // A zero byte may also mark the bytes above it, never those below, so the lowest
                // marked byte is a real match.
                return i + (Long.numberOfTrailingZeros(found) >>> 3);
            }
        }
        for (; i < to; i++) {
            byte c = b[i];
            if (c == key || c == '!' || c == '?') {
                return i;
            }
        }
        return -1;
    }

    private static long zeroBytes(long word) {
        return (word - ONES) & ~word & HIGHS;
    }

    /** True if {@code buf[start..end)} can be a namespace prefix: no colon, quote, slash, bracket or white space. */
    private boolean isPrefix(int start, int end) {
        skipScanned += end - start;
        for (int i = start; i < end; i++) {
            byte c = buf[i];
            if (c == ':' || c == '/' || c == '<' || c == '>' || c == '"' || c == '\'' || isWhitespace(c)) {
                return false;
            }
        }
        return true;
    }

    /** Consumes the comment, CDATA section or processing instruction at {@code pos}; returns its length. */
    private int skipMarkup() throws IOException {
        int open;
        byte[] close;
        if (buf[pos + 1] == '?') {
            open = 2;
            close = PI_END;
        } else {
            need(9);
            if (startsWith("<!--")) {
                open = 4;
                close = COMMENT_END;
            } else if (startsWith("<![CDATA[")) {
                open = 9;
                close = CDATA_END;
            } else if (startsWith("<!DOCTYPE")) {
                throw malformed("document type declarations are not allowed");
            } else {
                throw malformed("unexpected markup declaration");
            }
        }
        int at = find(close, open);
        if (at < 0) {
            throw unexpectedEof();
        }
        int length = at + close.length;
        pos += length;
        return length;
    }

    /**
     * Appends the decoded text of the element whose start tag was just read and consumes its end
     * tag. Text inside nested elements is included.
     */
    public void readTextInto(ByteBuilder out, boolean excelEscapes) throws IOException {
        readTextInto(out, excelEscapes, Integer.MAX_VALUE - 8);
    }

    /**
     * Like {@link #readTextInto(ByteBuilder, boolean)}, but stops early, in the middle of the
     * element, once {@code out} holds more than {@code maxLength} bytes. The caller then reports
     * the limit and stops reading.
     */
    public void readTextInto(ByteBuilder out, boolean excelEscapes, int maxLength) throws IOException {
        int target = depth - 1;
        while (out.length <= maxLength) {
            int event = next();
            String error = null;
            if (event == TEXT) {
                error = XmlText.decode(out, buf, textStart, textEnd, true, excelEscapes);
            } else if (event == CDATA) {
                error = XmlText.decode(out, buf, textStart, textEnd, false, excelEscapes);
            } else if (event == END && depth == target) {
                return;
            }
            if (error != null) {
                throw malformed(error);
            }
        }
    }
}
