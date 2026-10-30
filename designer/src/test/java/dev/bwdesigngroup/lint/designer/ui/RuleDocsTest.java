package dev.bwdesigngroup.lint.designer.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RuleDocsTest {

    @Test
    void rendersTheMarkdownRulePagesUse() {
        String html =
                RuleDocs.toHtml(
                        "# SCR101\n\n## What it does\n\nReports `x` <here>.\n\n* one\n* two\n\n```python\nif a < b:\n    pass\n```\n");

        assertTrue(html.contains("<h2>SCR101</h2>"), html);
        assertTrue(html.contains("<h3>What it does</h3>"), html);
        assertTrue(html.contains("<p>Reports <code>x</code> &lt;here&gt;.</p>"), html);
        assertTrue(html.contains("<ul><li>one</li><li>two</li></ul>"), html);
        assertTrue(html.contains("<pre>if a &lt; b:\n    pass\n</pre>"), html);
    }
}
