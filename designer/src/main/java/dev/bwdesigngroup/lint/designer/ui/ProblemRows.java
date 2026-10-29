package dev.bwdesigngroup.lint.designer.ui;

import dev.bwdesigngroup.lint.common.model.Category;
import dev.bwdesigngroup.lint.common.model.Finding;
import dev.bwdesigngroup.lint.common.model.Severity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The rows of the Problems list: a header per category, then its findings when expanded. */
public final class ProblemRows {

    /** One row of the list. */
    public sealed interface Row permits Header, Item {}

    /**
     * A category header.
     *
     * @param worst the worst severity among the category's findings
     */
    public record Header(Category category, int count, Severity worst, boolean expanded)
            implements Row {
        /** What screen readers and the list's accessible context read. */
        @Override
        public String toString() {
            return category.title() + " (" + count + ")";
        }
    }

    /** A finding. */
    public record Item(Finding finding) implements Row {
        @Override
        public String toString() {
            return finding.severity().wireName()
                    + " "
                    + finding.code()
                    + ": "
                    + finding.message()
                    + " ("
                    + Locations.describe(finding, true)
                    + ")";
        }
    }

    private ProblemRows() {}

    /**
     * Groups findings by category, worst categories first, and lists each group's findings in the
     * given order under its header when the group is expanded.
     *
     * @param collapsed the categories the user collapsed
     * @param expanded the categories the user expanded
     * @param autoCollapseAbove groups larger than this start collapsed unless expanded
     */
    public static List<Row> build(
            List<Finding> findings,
            Set<Category> collapsed,
            Set<Category> expanded,
            int autoCollapseAbove) {
        Map<Category, List<Finding>> groups = new EnumMap<>(Category.class);
        for (Finding f : findings) {
            groups.computeIfAbsent(f.category(), c -> new ArrayList<>()).add(f);
        }
        Map<Category, Severity> worst = new LinkedHashMap<>();
        groups.forEach(
                (c, list) ->
                        worst.put(
                                c,
                                list.stream()
                                        .map(Finding::severity)
                                        .min(Comparator.naturalOrder())
                                        .orElse(Severity.INFO)));
        List<Category> order = new ArrayList<>(groups.keySet());
        order.sort(
                Comparator.<Category, Severity>comparing(worst::get)
                        .thenComparing(Comparator.<Category>naturalOrder()));
        List<Row> rows = new ArrayList<>(findings.size() + order.size());
        for (Category c : order) {
            List<Finding> list = groups.get(c);
            boolean open =
                    expanded.contains(c)
                            || (!collapsed.contains(c) && list.size() <= autoCollapseAbove);
            rows.add(new Header(c, list.size(), worst.get(c), open));
            if (open) {
                for (Finding f : list) {
                    rows.add(new Item(f));
                }
            }
        }
        return rows;
    }
}
