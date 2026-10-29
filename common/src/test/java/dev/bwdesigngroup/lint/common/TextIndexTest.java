package dev.bwdesigngroup.lint.common;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TextIndexTest {

    @Test
    void ascii() {
        TextIndex index = new TextIndex("ab\ncd\n");

        assertEquals(0, index.offset(1, 1));
        assertEquals(4, index.offset(2, 2));
        assertEquals(3, index.lineCount());
    }

    @Test
    void columnsCountCodePointsNotUtf16Units() {
        // U+1F600 is one character but two Java chars: column 9 (the '+') is offset 9
        TextIndex index = new TextIndex("x = '😀' + y\n");

        assertEquals(9, index.offset(1, 9));
        assertEquals(9, index.columnOf(9));
        assertEquals(10, index.columnOf(10));
    }

    @Test
    void crlfEndsALineAtTheLineFeed() {
        TextIndex index = new TextIndex("a\r\nb\r\n");

        assertEquals(3, index.offset(2, 1));
        assertEquals(2, index.lineOf(3));
    }

    @Test
    void positionsPastTheEndAreClamped() {
        TextIndex index = new TextIndex("abc\nde");

        assertEquals(3, index.offset(1, 99));
        assertEquals(6, index.offset(9, 1));
        assertEquals(0, index.offset(0, 5));
    }

    @Test
    void lineEndIncludesTheNewline() {
        TextIndex index = new TextIndex("abc\nde");

        assertEquals(4, index.lineEnd(1));
        assertEquals(6, index.lineEnd(2));
    }
}
