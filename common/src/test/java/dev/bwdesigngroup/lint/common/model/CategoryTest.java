package dev.bwdesigngroup.lint.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class CategoryTest {

    @Test
    void prefixesFollowedByTheRuleNumber() {
        assertEquals(Category.SCR, Category.ofCode("SCR101"));
        assertEquals(Category.SEC, Category.ofCode("SEC003"));
        assertEquals(Category.A11Y, Category.ofCode("A11Y001"));
        assertEquals(Category.STYLE, Category.ofCode("STYLE001"));
        assertEquals(Category.BIND, Category.ofCode("bind004"));
    }

    @Test
    void unknownCodesAreOther() {
        assertEquals(Category.OTHER, Category.ofCode("XYZ001"));
        assertEquals(Category.OTHER, Category.ofCode("SCR"));
        assertEquals(Category.OTHER, Category.ofCode(null));
    }

    @Test
    void severityParsesTheLintersSpelling() {
        assertEquals(Severity.ERROR, Severity.parse("error"));
        assertEquals(Severity.WARNING, Severity.parse("WARNING"));
        assertEquals(Severity.INFO, Severity.parse("hint"));
        assertEquals("warning", Severity.WARNING.wireName());
    }

    @Test
    void wireNamesAreLowercaseInJson() {
        assertEquals("\"error\"", Wire.GSON.toJson(Severity.ERROR));
        assertEquals(Severity.INFO, Wire.GSON.fromJson("\"info\"", Severity.class));
    }
}
