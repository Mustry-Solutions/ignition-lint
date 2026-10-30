package dev.bwdesigngroup.lint.designer.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.bwdesigngroup.lint.common.model.Category;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;
import dev.bwdesigngroup.lint.designer.TestFindings;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ProblemRowsTest {

    private static List<Finding> findings() {
        List<Finding> out = new ArrayList<>();
        out.add(TestFindings.script("STYLE001", Severity.WARNING, "a", 1, 0, 1));
        out.add(TestFindings.script("SCR101", Severity.ERROR, "a", 2, 0, 1));
        out.add(TestFindings.script("SCR102", Severity.WARNING, "a", 3, 0, 1));
        return out;
    }

    @Test
    void categoriesWithTheWorstFindingsComeFirst() {
        List<ProblemRows.Row> rows = ProblemRows.build(findings(), Set.of(), Set.of(), 100);

        ProblemRows.Header scripts = (ProblemRows.Header) rows.get(0);
        assertEquals(Category.SCR, scripts.category());
        assertEquals(2, scripts.count());
        assertEquals(Severity.ERROR, scripts.worst());
        assertEquals(Category.STYLE, ((ProblemRows.Header) rows.get(3)).category());
        assertEquals(5, rows.size());
    }

    @Test
    void largeGroupsStartCollapsed() {
        List<ProblemRows.Row> rows = ProblemRows.build(findings(), Set.of(), Set.of(), 1);

        assertFalse(((ProblemRows.Header) rows.get(0)).expanded());
        assertTrue(((ProblemRows.Header) rows.get(1)).expanded());
        assertEquals(3, rows.size());
    }

    @Test
    void theUsersFoldingWins() {
        List<ProblemRows.Row> rows =
                ProblemRows.build(findings(), Set.of(Category.STYLE), Set.of(Category.SCR), 1);

        assertTrue(((ProblemRows.Header) rows.get(0)).expanded());
        assertFalse(((ProblemRows.Header) rows.get(3)).expanded());
    }
}
