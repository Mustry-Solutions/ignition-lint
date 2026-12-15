//! SCR203 unknown-system-keyword.

use crate::checker::Checker;
use crate::diagnostic::Severity;
use crate::registry::{Category, RuleMeta};
use crate::rule::{Hook, Phase, RuleImpl, ScriptRule, ScriptUnit};
use crate::rules::script::system_api::arity_problems;
use crate::rules::script::{report, semantic};

pub static META: RuleMeta = RuleMeta {
    code: "SCR203",
    name: "unknown-system-keyword",
    category: Category::Script,
    default_severity: Severity::Error,
    default_enabled: true,
    summary: "Keyword argument a `system.*` function does not accept",
    explanation: r#"## What it does

Reports keyword arguments to `system.*` functions that the function does
not accept in the scope the script runs in: any keyword passed to a
function implemented as a plain Java method (those take positional
arguments only), and a keyword that is not a parameter name of a function
implemented in Python.

Java functions marked `@KeywordArgs` can reject or silently ignore unknown
keywords. For these functions the rule reports a mismatch only if the
call matches a measured signature on another Ignition release.
For example, `system.tag.getConfiguration` has an `overridesOnly` parameter
on 8.3.6 that is absent on 8.3.3. The 8.3 family target warns about the difference.

The same exclusions as `SCR202` apply: calls that unpack arguments,
functions whose parameters the stubs do not know, and, in library
modules, calls that are valid in at least one scope where the function
exists.

## Why is this bad?

Jython can raise `TypeError` when the call runs ("takes no keyword
arguments" or "unexpected keyword argument").

## Example

```python
def runAction(self, event):
    later = system.date.addDays(date=system.date.now(), value=1)
```

Use instead:

```python
def runAction(self, event):
    later = system.date.addDays(system.date.now(), 1)
```
"#,
    ..RuleMeta::DEFAULT
};

pub static RULE: RuleImpl = RuleImpl {
    meta: &META,
    phase: Phase::Project,
    hooks: &[Hook::Script(&UnknownSystemKeyword)],
    options: None,
};

struct UnknownSystemKeyword;

impl ScriptRule for UnknownSystemKeyword {
    fn check_script(&self, cx: &mut Checker<'_, '_>, unit: &ScriptUnit<'_, '_>) {
        let Some(model) = semantic(cx, unit) else {
            return;
        };
        for p in arity_problems(cx.ignition_version(), model, unit) {
            if p.keyword {
                let warning = cx.severity().min(Severity::Warning);
                let finding = report(cx, unit, p.range, p.message);
                if p.partial {
                    finding.severity(warning);
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use crate::rules::script::testing::*;

    #[test]
    fn keyword_added_within_a_family() {
        let fixture = library(
            "m",
            "def read():\n    return system.tag.getConfiguration(basePath='[Site]', overridesOnly=True)\n",
        );
        let rules = &["SCR202", "SCR203"];
        let older = fixture.lint_target("8.3.3", rules);
        assert_eq!(flagged(&older), ["overridesOnly"]);
        assert_eq!(older[0].severity, crate::diagnostic::Severity::Error);
        assert!(fixture.lint_target("8.3.6", rules).is_empty());
        let family = fixture.lint_target("8.3", rules);
        assert_eq!(flagged(&family), ["overridesOnly"]);
        assert_eq!(family[0].severity, crate::diagnostic::Severity::Warning);
        assert!(family[0].message.contains("8.3.6"));
    }

    #[test]
    fn keywords_from_other_families() {
        let rules = &["SCR203"];
        let fixture = library(
            "m",
            "def read():\n    return system.tag.getConfiguration(basePath='[Site]', getChildren=True)\n",
        );
        for version in ["8.1", "8.1.48", "8.3", "8.3.11"] {
            let findings = fixture.lint_target(version, rules);
            assert_eq!(flagged(&findings), ["getChildren"], "{version}");
            assert_eq!(findings[0].severity, crate::diagnostic::Severity::Error);
        }
        assert!(fixture.lint_target("2027", rules).is_empty());
    }

    #[test]
    fn unknown_keywords_of_keyword_functions_are_not_reported() {
        // `@KeywordArgs` functions may ignore unknown keywords.
        let d = lint_module(
            "SCR203",
            "system.db.runPrepQuery('q', [1], db='x')\nsystem.perspective.openPopup('i', 'V', width=3)\n",
        );
        assert!(d.is_empty());
    }

    #[test]
    fn keywords_to_positional_functions() {
        let d = lint_module("SCR203", "system.date.addDays(date=d, value=1)\n");
        assert_eq!(flagged(&d), ["date"]);
        assert!(messages(&d)[0].contains("takes no keyword arguments"));
    }

    #[test]
    fn counts_are_left_to_scr202() {
        assert!(lint_module("SCR203", "system.date.now(1)\n").is_empty());
    }

    #[test]
    fn every_location() {
        assert_eq!(
            flagged_everywhere("SCR203", "\tsystem.date.addDays(dat\u{3d}d, value\u{3d}1)"),
            ["dat"]
        );
        let d = webdev("def doGet(request, session):\n\tsystem.date.now(x=5)\n").lint(&["SCR203"]);
        assert_eq!(flagged(&d), ["x"]);
    }
}
