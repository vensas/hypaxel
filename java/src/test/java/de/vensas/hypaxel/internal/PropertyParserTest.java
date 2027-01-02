package de.vensas.hypaxel.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PropertyParserTest {
    private static final Instant NOON = Instant.parse("2024-05-01T12:00:00Z");

    @Test
    void parsesTheW3cdtfFormsProducersWrite() {
        assertEquals(Instant.parse("2024-02-29T23:59:58Z"), PropertyParser.parseDate("2024-02-29T23:59:58Z"));
        assertEquals(NOON, PropertyParser.parseDate("2024-05-01T12:00:00.123456789Z"));
        assertEquals(NOON, PropertyParser.parseDate("2024-05-01T14:00:00+02:00"));
        assertEquals(NOON, PropertyParser.parseDate("2024-05-01T07:30:00-04:30"));
        assertEquals(NOON, PropertyParser.parseDate("2024-05-01T12:00:00"));
        assertEquals(NOON, PropertyParser.parseDate("2024-05-01t12:00z"));
        assertEquals(NOON, PropertyParser.parseDate("2024-05-01 12:00"));
        assertEquals(Instant.parse("2024-05-01T00:00:00Z"), PropertyParser.parseDate(" 2024-05-01 "));
        assertEquals(Instant.parse("2024-05-01T00:00:00Z"), PropertyParser.parseDate("2024-05"));
        assertEquals(Instant.parse("2024-01-01T00:00:00Z"), PropertyParser.parseDate("2024"));
        assertEquals(Instant.parse("2024-05-01T12:00:59Z"), PropertyParser.parseDate("2024-05-01T12:00:60Z"), "leap seconds are clamped");
        assertEquals(Instant.parse("0001-01-01T00:00:00Z"), PropertyParser.parseDate("0001-01-01T00:00:00Z"));
        assertEquals(Instant.parse("9999-12-31T23:59:59Z"), PropertyParser.parseDate("9999-12-31T23:59:59Z"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "yesterday", "2024-13-01", "2024-02-30", "2023-02-29", "2024-05-01T25:00:00Z", "2024-05-01T24:00:00Z",
        "2024-05-01T12:00:00X", "2024-05-01T12:00:00+2", "2024-05-01T12:00:00+02-00", "2024-05-01T12:60:00Z", "2024-05-01T12:00:61Z", "2024-05-01T12:00:00.Z",
        "2024-05-01T12", "2024-05-01T12-00", "2024-05T12:00", "0000-01-01", "0001-01-01T00:00:00+00:01", "9999-12-31T23:59:59-00:01",
        "2024-5-01", "2024-05-1", "２０２４", "2024-05-01T12:00:00+24:00", "2024-05-01T12:00:00+02:60", "2024-05-01x"})
    void rejectsWhatIsNotADate(String text) {
        assertNull(PropertyParser.parseDate(text), text);
    }
}
