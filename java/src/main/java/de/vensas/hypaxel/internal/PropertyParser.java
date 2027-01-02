package de.vensas.hypaxel.internal;

import de.vensas.hypaxel.DocumentProperties;
import de.vensas.hypaxel.XlsxException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Reads the document property parts ({@code docProps/core.xml}, {@code app.xml} and {@code custom.xml}). */
final class PropertyParser {
    /** Most custom properties read from one workbook. */
    static final int MAX_CUSTOM_PROPERTIES = 10_000;
    /** Most text read from the property parts together. */
    static final long MAX_PROPERTY_BYTES = 16 * 1024 * 1024;

    /** Seconds from 1970-01-01 to 0001-01-01 and to 10000-01-01. */
    private static final long MIN_EPOCH_SECOND = -62_135_596_800L;
    private static final long MAX_EPOCH_SECOND = 253_402_300_800L;

    private static final byte[][] CORE = names("title", "subject", "creator", "keywords", "description", "lastModifiedBy",
            "category", "contentStatus", "created", "modified");
    private static final byte[][] EXTENDED = names("Company", "Manager", "Application");
    private static final byte[] PROPERTY = Ascii.bytes("property");
    private static final byte[] NAME = Ascii.bytes("name");

    /** The properties read so far, the text budget left and the custom names seen (lower case). */
    private final DocumentProperties.Builder builder = DocumentProperties.builder();
    private final ByteBuilder text = new ByteBuilder(256);
    private final Set<String> customNames = new HashSet<>();
    private long budget = MAX_PROPERTY_BYTES;

    DocumentProperties build() {
        return builder.build();
    }

    private static byte[][] names(String... names) {
        byte[][] bytes = new byte[names.length][];
        for (int i = 0; i < names.length; i++) {
            bytes[i] = Ascii.bytes(names[i]);
        }
        return bytes;
    }

    void parseCore(XmlReader xml) throws IOException {
        readChildren(xml, CORE, (field, value) -> {
            switch (field) {
                case 0 -> builder.title(value);
                case 1 -> builder.subject(value);
                case 2 -> builder.author(value);
                case 3 -> builder.keywords(value);
                case 4 -> builder.description(value);
                case 5 -> builder.lastModifiedBy(value);
                case 6 -> builder.category(value);
                case 7 -> builder.status(value);
                case 8 -> builder.created(parseDate(value));
                default -> builder.modified(parseDate(value));
            }
        });
    }

    void parseExtended(XmlReader xml) throws IOException {
        readChildren(xml, EXTENDED, (field, value) -> {
            switch (field) {
                case 0 -> builder.company(value);
                case 1 -> builder.manager(value);
                default -> builder.application(value);
            }
        });
    }

    @FunctionalInterface
    private interface Field {
        void set(int field, String value);
    }

    /**
     * Reads the children of the root element whose local name is in {@code wanted}; deeper
     * elements and other children are skipped. Empty and whitespace-only text reads as not set,
     * since LibreOffice writes empty elements for fields that are not set.
     */
    private void readChildren(XmlReader xml, byte[][] wanted, Field field) throws IOException {
        while (true) {
            int event = xml.next();
            if (event == XmlReader.EOF) {
                return;
            }
            if (event != XmlReader.START || xml.depth() == 1) {
                continue;
            }
            int index = indexOf(xml, wanted);
            if (index < 0) {
                xml.skipElement();
                continue;
            }
            String value = readText(xml, 0);
            if (!value.isBlank()) {
                field.set(index, value);
            }
        }
    }

    private static int indexOf(XmlReader xml, byte[][] wanted) {
        for (int i = 0; i < wanted.length; i++) {
            if (xml.nameIs(wanted[i])) {
                return i;
            }
        }
        return -1;
    }

    /** Reads the text of the element whose start tag was just read, charging it and {@code extra} bytes to the budget. */
    private String readText(XmlReader xml, long extra) throws IOException {
        text.clear();
        xml.readTextInto(text, false, (int) Math.min(budget, Integer.MAX_VALUE - 8));
        budget -= text.length() + extra;
        if (budget < 0) {
            throw new XlsxException(XlsxException.Kind.LIMIT_EXCEEDED,
                    "the document properties hold more than " + MAX_PROPERTY_BYTES + " bytes of text");
        }
        return text.toString();
    }

    void parseCustom(XmlReader xml) throws IOException {
        while (true) {
            int event = xml.next();
            if (event == XmlReader.EOF) {
                return;
            }
            if (event != XmlReader.START || xml.depth() == 1) {
                continue;
            }
            if (!xml.nameIs(PROPERTY)) {
                xml.skipElement();
                continue;
            }
            String name = xml.attribute(NAME);
            if (name == null) {
                name = "";
            }
            long nameBytes = name.getBytes(StandardCharsets.UTF_8).length;
            // The value is the property's one child element.
            Object value = null;
            while (true) {
                int child = xml.next();
                if (child == XmlReader.END && xml.depth() == 1) {
                    break;
                }
                if (child != XmlReader.START && child != XmlReader.EMPTY) {
                    continue;
                }
                String kind = new String(xml.buffer(), xml.nameStart, xml.nameEnd - xml.nameStart, StandardCharsets.UTF_8);
                // A self-closing value such as <vt:lpwstr/> is empty.
                String content = child == XmlReader.EMPTY ? "" : readText(xml, nameBytes);
                if (value == null) {
                    value = convert(kind, content);
                }
            }
            if (value == null || name.isEmpty()) {
                continue;
            }
            if (customNames.add(name.toLowerCase(Locale.ROOT)) && customNames.size() > MAX_CUSTOM_PROPERTIES) {
                throw new XlsxException(XlsxException.Kind.LIMIT_EXCEEDED,
                        "the workbook has more than " + MAX_CUSTOM_PROPERTIES + " custom properties");
            }
            if (value instanceof String s) {
                builder.custom(name, s);
            } else if (value instanceof Double d) {
                builder.custom(name, d.doubleValue());
            } else if (value instanceof Boolean b) {
                builder.custom(name, b.booleanValue());
            } else {
                builder.custom(name, (Instant) value);
            }
        }
    }

    /**
     * Converts a {@code vt:} value. Types without a counterpart (vectors, blobs, currency, errors)
     * give null, and the property is left out.
     */
    private static Object convert(String kind, String text) {
        switch (kind) {
            case "lpwstr", "lpstr", "bstr" -> {
                return text;
            }
            case "i1", "i2", "i4", "i8", "int", "ui1", "ui2", "ui4", "ui8", "uint", "r4", "r8", "decimal" -> {
                String number = text.strip();
                if (number.isEmpty() || !Numbers.isDecimalSyntax(number)) {
                    return null;
                }
                try {
                    double value = Double.parseDouble(number);
                    return Double.isFinite(value) ? value : null;
                } catch (NumberFormatException e) {
                    return null;
                }
            }
            case "bool" -> {
                return switch (text.strip()) {
                    case "true", "1" -> Boolean.TRUE;
                    case "false", "0" -> Boolean.FALSE;
                    default -> null;
                };
            }
            case "filetime", "date" -> {
                Instant date = parseDate(text);
                return date != null ? date : text;
            }
            default -> {
                return null;
            }
        }
    }

    /**
     * Parses a W3CDTF date as the properties parts store it: {@code 2024-05-01T12:30:00Z}, with
     * optional fractional seconds (dropped) and a {@code Z}, {@code +hh:mm} or {@code -hh:mm} offset
     * (a missing offset is read as UTC), or a date alone, a year and month, or a year. Returns null
     * if the text is not such a date or lies outside the years 1 to 9999.
     */
    static Instant parseDate(String text) {
        String s = text.strip();
        int n = s.length();
        int year = digits(s, 0, 4);
        if (year < 0) {
            return null;
        }
        int month = 1;
        int day = 1;
        int at = 4;
        if (at < n && s.charAt(at) == '-') {
            month = digits(s, 5, 2);
            at = 7;
            if (at < n && s.charAt(at) == '-') {
                day = digits(s, 8, 2);
                at = 10;
            }
        }
        int hour = 0;
        int minute = 0;
        int second = 0;
        int offset = 0;
        if (at == 10 && at < n && (s.charAt(at) == 'T' || s.charAt(at) == 't' || s.charAt(at) == ' ')) {
            hour = digits(s, 11, 2);
            if (n <= 13 || s.charAt(13) != ':') {
                return null;
            }
            minute = digits(s, 14, 2);
            at = 16;
            if (at < n && s.charAt(at) == ':') {
                second = digits(s, 17, 2);
                at = 19;
                if (at < n && s.charAt(at) == '.') {
                    int start = ++at;
                    while (at < n && s.charAt(at) >= '0' && s.charAt(at) <= '9') {
                        at++;
                    }
                    if (at == start) {
                        return null;
                    }
                }
            }
            if (at < n) {
                char c = s.charAt(at);
                if (c == 'Z' || c == 'z') {
                    at++;
                } else if (c == '+' || c == '-') {
                    int offsetHours = digits(s, at + 1, 2);
                    int offsetMinutes = digits(s, at + 4, 2);
                    if (offsetHours < 0 || offsetMinutes < 0 || s.charAt(at + 3) != ':' || offsetHours > 23 || offsetMinutes > 59) {
                        return null;
                    }
                    int minutes = offsetHours * 60 + offsetMinutes;
                    offset = c == '+' ? minutes : -minutes;
                    at += 6;
                } else {
                    return null;
                }
            }
        }
        if (at != n || month < 0 || day < 0 || hour < 0 || minute < 0 || second < 0) {
            return null;
        }
        if (year < 1 || month < 1 || month > 12 || day < 1 || hour > 23 || minute > 59 || second > 60) {
            return null;
        }
        if (day > LocalDate.of(year, month, 1).lengthOfMonth()) {
            return null;
        }
        // 24:00:00 is not accepted; a leap second (:60) is read as :59.
        long local = LocalDate.of(year, month, day).toEpochDay() * 86_400 + hour * 3600L + minute * 60L + Math.min(second, 59);
        long epochSecond = local - offset * 60L;
        if (epochSecond < MIN_EPOCH_SECOND || epochSecond >= MAX_EPOCH_SECOND) {
            return null;
        }
        return Instant.ofEpochSecond(epochSecond);
    }

    /** The number written with {@code count} ASCII digits at {@code from}, or -1. */
    private static int digits(String s, int from, int count) {
        if (from + count > s.length()) {
            return -1;
        }
        int value = 0;
        for (int i = from; i < from + count; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            value = value * 10 + (c - '0');
        }
        return value;
    }
}
