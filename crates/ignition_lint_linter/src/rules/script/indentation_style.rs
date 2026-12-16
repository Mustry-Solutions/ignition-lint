//! SCR125 indentation-style.

use ignition_lint_python::TokenKind;
use ignition_lint_text::{TextRange, TextSize};

use crate::checker::Checker;
use crate::diagnostic::Severity;
use crate::options::OptionReader;
use crate::registry::{Category, OptionMeta, OptionType, RuleMeta};
use crate::rule::{Hook, ParsedOptions, Phase, RuleImpl, ScriptRule, ScriptUnit};
use crate::rules::script::{in_header, report};

pub static META: RuleMeta = RuleMeta {
    code: "SCR125",
    name: "indentation-style",
    category: Category::Script,
    default_severity: Severity::Info,
    default_enabled: false,
    summary: "Script line indented with another character than the project's",
    explanation: r#"## What it does

Reports script lines whose indentation uses another character than the
one `style` names: with `style = "tab"` (the default) a line indented
with spaces, or with a tab and spaces; with `style = "space"` a line
indented with a tab. It checks library modules, event files and every
script embedded in a view or another resource; in an embedded script
only the body is checked, not the header Ignition generates.

Only the indentation of statement lines counts: the whitespace before
the first token of a statement or of a clause (`else:`, `except:`, a
decorator), which is what Jython measures to open and close blocks.
Continuation lines inside brackets or after a backslash, lines inside a
multi-line string, comment-only lines and blank lines are not
indentation and are not reported, so spaces that align a continuation
line are fine with either style. When a statement starts with an
indented backslash on a line of its own, Jython measures the whitespace
before that backslash. The rule checks that line and ignores the
alignment of the following lines.
Scripts that do not parse are not checked (`SCR001` reports them).

Ignition 8.3 stores the bodies of Perspective and tag event scripts,
and writes the bodies of gateway, session and WebDev event files,
indented with one tab per level, the outermost body level included.
With `style = "space"` every line of such a body that Ignition wrote is
reported; use that style for projects that keep their scripts indented
with spaces everywhere, or limit it to library modules with a
per-path override.

## Why is this bad?

A script indented two ways is harder to read and to edit, and the
indentation changes back and forth in version control as developers
with different editors touch it.

A mix is also a hazard. Jython 2.7, like Python 2, accepts tabs and
spaces in the same block and reads a tab as advancing to the next
multiple of 8 columns, measured with the Jython of Ignition 8.3.3 and
8.3.11: the example below runs and returns 1 for `[1, 2, 3]`. An
editor that shows a tab narrower than 8 columns shows the code nested
differently from how it runs: `return result` is inside the loop for
Jython (the function returns after the first row), while an editor with
4-column tabs shows it after the loop.

## Example

The loop is indented with spaces, the `return` with one tab:

```python
def total(rows):
    result = 0
    for row in rows:
        result += row
	return result
```

Use instead (tabs throughout, the return after the loop):

```python
def total(rows):
	result = 0
	for row in rows:
		result += row
	return result
```

## Options

* `style`: `"tab"` or `"space"`, the character that indents statement
  lines.

## Fix

None: replacing the indentation can change which block a line belongs
to, so it is left to the editor.

## pylint

pylint's `W0311 bad-indentation` reports such lines too when its
`indent-string` is a tab (as in the pylintrc ign-lint ships), together
with lines nested at an unexpected depth, which this rule does not check.
"#,
    options: &[OptionMeta {
        name: "style",
        ty: OptionType::String,
        default: r#""tab""#,
        description: "\"tab\" or \"space\": the character that indents statement lines.",
    }],
    ..RuleMeta::DEFAULT
};

pub static RULE: RuleImpl = RuleImpl {
    meta: &META,
    phase: Phase::Local,
    hooks: &[Hook::Script(&IndentationStyle)],
    options: Some(parse_options),
};

#[derive(Clone, Copy)]
enum Style {
    Tab,
    Space,
}

struct Options {
    style: Style,
}

fn parse_options(o: &OptionReader<'_>) -> Result<ParsedOptions, String> {
    let style = match o.string("style")?.as_str() {
        "tab" => Style::Tab,
        "space" => Style::Space,
        other => {
            return Err(format!(
                "`style` must be \"tab\" or \"space\", found `{other}`"
            ));
        }
    };
    Ok(Box::new(Options { style }))
}

struct IndentationStyle;

impl ScriptRule for IndentationStyle {
    fn check_script(&self, cx: &mut Checker<'_, '_>, unit: &ScriptUnit<'_, '_>) {
        if !unit.parsed.errors.is_empty() {
            return;
        }
        let style = cx.options::<Options>().style;
        let source: &str = &unit.script.source;
        for range in statement_indents(source) {
            if in_header(unit, range) {
                continue;
            }
            let text = range.slice(source);
            let (spaces, tabs) = (text.contains(' '), text.contains('\t'));
            let (wrong, expected) = match style {
                Style::Tab => (spaces, "tab"),
                Style::Space => (tabs, "space"),
            };
            if !wrong {
                continue;
            }
            let found = match (tabs, spaces) {
                (true, true) => "tabs and spaces",
                (true, false) => "tabs",
                _ => "spaces",
            };
            let _ = report(
                cx,
                unit,
                range,
                format!(
                    "Indented with {found}; the project indents with {expected}s (`style = \"{expected}\"`)"
                ),
            );
        }
    }
}

/// The indentation Jython measures at the start of each logical line.
/// Continuations and lines inside strings start no logical line.
fn statement_indents(source: &str) -> Vec<TextRange> {
    let (tokens, _) = ignition_lint_python::tokenize(source);
    let mut out = Vec::new();
    // Where the text of the next logical line starts, once a `NEWLINE`
    // (or the start of the script) has ended the previous one.
    let mut after_newline = Some(TextSize::ZERO);
    for token in tokens {
        match token.kind {
            TokenKind::Newline => {
                after_newline = Some(token.range.end());
                continue;
            }
            TokenKind::Indent | TokenKind::Dedent => continue,
            TokenKind::EndOfFile => break,
            _ => {}
        }
        let Some(after) = after_newline.take() else {
            continue;
        };
        let start = token.range.start();
        if after >= start {
            continue;
        }
        let mut line_start = after;
        let prefix = TextRange::new(after, start).slice(source);
        for line in prefix.split_inclusive('\n') {
            let rest = line.trim_start_matches([' ', '\t']);
            if line.ends_with('\n')
                && (rest.starts_with('#') || rest.trim_matches(['\x0c', '\r', '\n']).is_empty())
            {
                line_start = line_start + TextSize::of(line);
                continue;
            }
            // Stop at the first non-blank, non-comment line. It may
            // start with a backslash or with text the lexer dropped.
            let len = line.len() - rest.len();
            if len > 0 && matches!(rest, "" | "\\\n" | "\\\r\n") {
                out.push(TextRange::at(line_start, TextSize::from(len)));
            }
            break;
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use crate::rules::script::testing::*;

    fn lint_style(style: &str, code: &str) -> Vec<crate::Diagnostic> {
        library("m", code).lint_with(&[("SCR125", &format!("style = \"{style}\""))])
    }

    #[test]
    fn reports_statement_lines_indented_with_spaces() {
        let code = "def f(x):\n\tif x:\n\t    \treturn 1\n        y = 2\n\treturn y\n";
        let d = lint_module("SCR125", code);
        assert_eq!(
            lines(&d),
            [(3, "\t    \t".to_owned()), (4, "        ".to_owned())]
        );
        assert_eq!(
            messages(&d),
            [
                "Indented with tabs and spaces; the project indents with tabs (`style = \"tab\"`)",
                "Indented with spaces; the project indents with tabs (`style = \"tab\"`)",
            ]
        );
    }

    /// A tab followed by spaces on a statement line is mixed: the spaces
    /// are part of the indentation Jython measures, not alignment.
    #[test]
    fn tab_then_spaces_is_mixed() {
        let code = "def f(x):\n\tif x:\n\t    return 1\n\treturn 2\n";
        let d = lint_module("SCR125", code);
        assert_eq!(lines(&d), [(3, "\t    ".to_owned())]);
    }

    #[test]
    fn space_style_reports_tabs() {
        let code = "def f(x):\n    if x:\n\treturn 1\n    \ty = 2\n    return 3\n";
        let d = lint_style("space", code);
        assert_eq!(lines(&d), [(3, "\t".to_owned()), (4, "    \t".to_owned())]);
        assert_eq!(
            messages(&d)[0],
            "Indented with tabs; the project indents with spaces (`style = \"space\"`)"
        );
        let clean = "def f(x):\n    if x:\n        return 1\n    return 3\n";
        assert!(lint_style("space", clean).is_empty());
        assert!(!lint_module("SCR125", clean).is_empty());
    }

    /// Clause headers and decorators are statement lines; their indentation
    /// counts like any statement's.
    #[test]
    fn clause_headers_and_decorators_count() {
        let code = "class C(object):\n        @staticmethod\n\tdef g():\n\t\ttry:\n\t\t\tpass\n\t        except ValueError:\n\t\t\tpass\n";
        assert!(library("m", code).lint(&["SCR001"]).is_empty());
        let d = lint_module("SCR125", code);
        assert_eq!(
            lines(&d),
            [(2, "        ".to_owned()), (6, "\t        ".to_owned())]
        );
    }

    /// Continuation lines (brackets, backslashes), lines inside multi-line
    /// strings, comment-only and blank lines are not indentation.
    #[test]
    fn continuation_strings_comments_and_blank_lines_are_not_indentation() {
        let code = concat!(
            "def f(a, b):\n",
            "\tx = g(a,\n",
            "\t      b)\n",
            "\ty = a + \\\n",
            "        b\n",
            "\ts = '''\n",
            "    inside\n",
            "\t  also inside'''\n",
            "    # a comment\n",
            "    \n",
            "\tz = {\n",
            "    'k': 1,\n",
            "\t}\n",
            "\treturn x, y, s, z\n",
        );
        assert!(lint_module("SCR125", code).is_empty());
        let spaces = "def f(a, b):\n    x = g(a,\n\tb)\n    # c\n\t\n    return x\n";
        assert!(lint_style("space", spaces).is_empty());
    }

    /// A statement after `;` or after a colon on the same line starts no
    /// line; module-level code has no indentation.
    #[test]
    fn statements_not_at_line_start_are_not_indented() {
        let code = "x = 1;  y = 2\nif x:  y = 3\ndef f():\n\tpass;    pass\n";
        assert!(lint_module("SCR125", code).is_empty());
    }

    /// Jython reads a tab as advancing to the next multiple of 8 columns
    /// and accepts tabs and spaces in one block. Verified with
    /// `oracle/run-oracle.sh --run` on Ignition 8.3.3's and 8.3.11's
    /// Jython: this function returns 1 for `[1, 2, 3]` (the tab puts the
    /// `return` at column 8, inside the loop). Both forms parse; the rule
    /// reports the minority character on each statement line.
    #[test]
    fn mixed_blocks_that_jython_accepts_are_reported() {
        let code = "def total(rows):\n    result = 0\n    for row in rows:\n        result += row\n\treturn result\n";
        assert!(library("m", code).lint(&["SCR001"]).is_empty());
        let d = lint_module("SCR125", code);
        assert_eq!(lines(&d).iter().map(|l| l.0).collect::<Vec<_>>(), [2, 3, 4]);
        let d = lint_style("space", code);
        assert_eq!(lines(&d), [(5, "\t".to_owned())]);
    }

    #[test]
    fn clean_and_broken_scripts_are_not_reported() {
        assert!(lint_module("SCR125", "def f():\n\tif 1:\n\t\treturn 2\n").is_empty());
        assert!(lint_module("SCR125", "x = 1\ny = 2\n").is_empty());
        assert!(lint_module("SCR125", "def f():\n    x = (\n").is_empty());
        assert!(lint_module("SCR125", "def f():\n  \tx = 1\n\t y = 2\n").is_empty());
    }

    /// An unterminated single-quoted string is dropped with its line break
    /// and the lexer reads on: the next line continues the logical line, so
    /// its leading whitespace is no indentation. When the dropped string starts a line, Jython measured the
    /// indentation before it, not the next line's: stay silent.
    #[test]
    fn dropped_text_is_not_indentation() {
        for code in [
            "def f():\n\tv = 'ab\n    + 1\n\treturn v\n",
            "def f():\n\t'ab\n    x = 1\n\treturn x\n",
        ] {
            assert!(library("m", code).lint(&["SCR001"]).is_empty(), "{code:?}");
            assert!(lint_module("SCR125", code).is_empty(), "{code:?}");
        }
    }

    /// Jython measures the indentation before a backslash continuation,
    /// not the indentation of the line it continues on. Verified with the
    /// run oracle on Ignition 8.3.3's Jython: the first script runs (the
    /// tab is the indentation), and with four spaces before the backslash
    /// under an eight-column block it fails with "unindent does not match
    /// any outer indentation level".
    #[test]
    fn indentation_before_a_backslash_line_is_what_counts() {
        let code = "def f():\n\tx = 1\n\t\\\n    y = 2\n\treturn x\n";
        assert!(library("m", code).lint(&["SCR001"]).is_empty());
        assert!(lint_module("SCR125", code).is_empty());
        // Blank and comment lines before a statement do not hide it.
        let code = "def f():\n\tx = 1\n\n    # note \\\n        y = 2\n";
        assert_eq!(
            lines(&lint_module("SCR125", code)),
            [(5, "        ".to_owned())]
        );
    }

    #[test]
    fn reports_only_the_indent_before_the_first_backslash() {
        for code in [
            "def f():\n    \\\n\tx = 1\n",
            "def f():\n    \\\nx = 1\n",
            "def f():\n    \\\n  \\\nx = 1\n",
        ] {
            assert!(library("m", code).lint(&["SCR001"]).is_empty(), "{code:?}");
            assert_eq!(
                lines(&lint_module("SCR125", code)),
                [(2, "    ".to_owned())]
            );
            assert!(lint_style("space", code).is_empty());
        }
        let code = "def f():\r\n    # note \\\r\n\r\n\t\\\r\n    x = 1\r\n";
        assert_eq!(lines(&lint_style("space", code)), [(4, "\t".to_owned())]);
        assert!(lint_module("SCR125", code).is_empty());
        let f = view(ViewScript::Action, "\t  \\\n    x = 1");
        assert_eq!(decoded_flagged(&f.lint(&["SCR125"])), ["\t  "]);
    }

    #[test]
    fn invalid_style_is_a_config_error() {
        let f = library("m", "def f():\n    x = 1\n");
        let settings =
            crate::rules::test_support::settings(f.root(), &[("SCR125", "style = \"tabs\"")]);
        let result = crate::engine::check(
            &settings,
            &[f.root().to_path_buf()],
            &crate::engine::CheckOptions::default(),
        );
        assert!(
            result.errors[0].message.contains("`style` must be"),
            "{:?}",
            result.errors
        );
    }

    #[test]
    fn embedded_scripts_keep_their_escapes() {
        let f = view(
            ViewScript::Action,
            "\tif self.x \u{3d}\u{3d} 1:\n\t    \tself.props.text \u{3d} 'a'\n  \tself.y \u{3d} 2",
        );
        let d = f.lint(&["SCR125"]);
        assert_eq!(decoded_flagged(&d), ["\t    \t", "  \t"]);
        let raw: Vec<&str> = d.iter().map(|d| d.range.slice(d.file.text())).collect();
        assert_eq!(raw, ["\\t    \\t", "  \\t"]);
        assert_eq!(
            flagged_everywhere(
                "SCR125",
                "\tx = 1\n        y = 2\n\tif x:\n\t\tz = (1,\n          2)\n"
            ),
            ["        "]
        );
        // `style = "space"` reports every tab-indented line of a body as
        // Ignition stores it, the outermost level included; a body
        // indented with spaces is clean.
        let stored = "\tif self.x \u{3d}\u{3d} 1:\n\t\tself.y \u{3d} 2\n\tself.z \u{3d} 3";
        let d = view(ViewScript::Action, stored).lint_with(&[("SCR125", "style = \"space\"")]);
        assert_eq!(decoded_flagged(&d), ["\t", "\t\t", "\t"]);
        let spaces = "    if self.x \u{3d}\u{3d} 1:\n        self.y \u{3d} 2\n    self.z \u{3d} 3";
        let f = view(ViewScript::Action, spaces);
        assert!(f.lint_with(&[("SCR125", "style = \"space\"")]).is_empty());
        assert_eq!(f.lint(&["SCR125"]).len(), 3);
        // The body of a canonical event file is checked; its header is not.
        let d =
            gateway_timer("def handleTimerEvent():\n\tx = 1\n        y = 2\n").lint(&["SCR125"]);
        assert_eq!(flagged(&d), ["        "]);
    }
}
