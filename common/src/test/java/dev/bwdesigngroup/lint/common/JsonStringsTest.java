package dev.bwdesigngroup.lint.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class JsonStringsTest {

    @Test
    void decodesTheLiteralAroundAFinding() {
        String json = "{\"script\": \"\\tqty = 5\\n\\tsystem.x(\\\"a\\\")\"}";
        int at = json.indexOf("qty");

        JsonStrings.Decoded d = new JsonStrings(json).decodeAt(at, 3);

        assertEquals("\tqty = 5\n\tsystem.x(\"a\")", d.value());
        assertEquals(1, d.offset());
        assertEquals(3, d.length());
    }

    @Test
    void escapesBeforeTheFindingShiftItsOffset() {
        String json = "[\"\\u00e9\\n\\\"x\\\" y\"]";
        int at = json.indexOf(" y") + 1;

        JsonStrings.Decoded d = new JsonStrings(json).decodeAt(at, 1);

        assertEquals("é\n\"x\" y", d.value());
        assertEquals("y", d.value().substring(d.offset(), d.offset() + d.length()));
    }

    @Test
    void outsideALiteralIsNull() {
        String json = "{\"a\": 1}";

        assertNull(new JsonStrings(json).decodeAt(json.indexOf('1'), 1));
        assertNull(new JsonStrings(json).decodeAt(0, 1));
    }

    @Test
    void aRangeOverTwoLiteralsIsNull() {
        String json = "[\"ab\", \"cd\"]";

        assertNull(new JsonStrings(json).decodeAt(json.indexOf('b'), 6));
    }
}
