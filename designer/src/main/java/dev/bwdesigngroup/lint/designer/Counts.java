package dev.bwdesigngroup.lint.designer;

import dev.bwdesigngroup.lint.common.model.Finding;
import java.util.Collection;

/** How many findings of each severity, and how many of them have a safe fix. */
public record Counts(int errors, int warnings, int infos, int safeFixes) {
    public static final Counts NONE = new Counts(0, 0, 0, 0);

    public static Counts of(Collection<Finding> findings) {
        int e = 0;
        int w = 0;
        int i = 0;
        int f = 0;
        for (Finding finding : findings) {
            switch (finding.severity()) {
                case ERROR:
                    e++;
                    break;
                case WARNING:
                    w++;
                    break;
                default:
                    i++;
                    break;
            }
            if (finding.hasSafeFix()) {
                f++;
            }
        }
        return new Counts(e, w, i, f);
    }

    public int total() {
        return errors + warnings + infos;
    }
}
