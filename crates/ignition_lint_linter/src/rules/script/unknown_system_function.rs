//! SCR201 unknown-system-function.

use ignition_lint_python::ast::{Alias, Expr, ExprContext, Identifier, Stmt};
use ignition_lint_stubs::Member;

use crate::checker::Checker;
use crate::diagnostic::Severity;
use crate::options::OptionReader;
use crate::registry::{Category, OptionMeta, OptionType, RuleMeta};
use crate::rule::{Hook, ParsedOptions, Phase, RuleImpl, ScriptRule, ScriptUnit};
use crate::rules::helpers::wildcard_match;
use crate::rules::script::system_api::system_path;
use crate::rules::script::{report, semantic, walk_exprs, walk_stmts};
use crate::suggest::{closest, levenshtein};

pub static META: RuleMeta = RuleMeta {
    code: "SCR201",
    name: "unknown-system-function",
    category: Category::Script,
    default_severity: Severity::Error,
    default_enabled: true,
    summary: "`system.*` member missing from the selected Ignition version",
    explanation: r#"## What it does

Reports `system.x.y` (and the legacy alias `fpmi.x.y`) where `y` is not a
function, constant, object or package of the package `system.x` in any
scope of the selected Ignition version (gateway, Vision Client or Designer). Absolute imports are checked at the import. Aliases are
followed: after `db = system.db`, `db.runQery(...)` is checked as
`system.db.runQery`. The chain is checked up to the first member that is
not a package: what follows a function, constant or object
(`system.net.httpClient().get`) is not checked. A local variable named
`system` that is not an alias of the scripting API is not checked.

The member list comes from a reference gateway for each version with
Ignition's standard modules. Third-party modules add their own top-level
packages (for example a MES module's `system.mes`) and sometimes add
functions to Ignition's own packages. By default the rule reports a
missing name if another supported version provides it or if it closely
resembles a known member of the same package. A near miss has
different letter case, one edit for names of four or more letters, or
up to two edits for names of eight or more
(`system.tag.readBlockng`, `system.Tag`, `system.datset`). The message
suggests a correction for near misses. In strict mode every unknown member
of a known package is reported; list the members your modules add in
`allow`.

An exact release checks that release's API. A family such as `8.3` warns
when a name exists only on some measured patches. For example, `system.config`
is present on 8.3.8 and absent on 8.3.3.

## Why is this bad?

The script raises `AttributeError` when it reaches the name: usually a
typo or a function that only existed in an older Ignition version.

## Example

```python
def runAction(self, event):
    values = system.tag.readBlockng(["[default]Line/Speed"])
```

Use instead:

```python
def runAction(self, event):
    values = system.tag.readBlocking(["[default]Line/Speed"])
```

## Options

* `allow` (default `[]`): extra `system.*` paths that exist on your
  gateways (from third-party or in-house modules). `*` matches any
  characters, `?` one character, and a path also allows everything below
  it, for example `["system.mes", "system.util.myCompanyHelper"]`.
  Listing a path here only silences this rule: a `system.*` member that
  Ignition 8.3 does not have may run code or read files, so it still keeps
  the safe fixes of other rules from being safe until the project lists
  it under `[fix] vetted-system-functions`.
"#,
    options: &[OptionMeta {
        name: "allow",
        ty: OptionType::StringList,
        default: "[]",
        description: "Extra `system.*` paths (wildcards `*`, `?`) that exist on your gateways.",
    }],
    ..RuleMeta::DEFAULT
};

pub static RULE: RuleImpl = RuleImpl {
    meta: &META,
    phase: Phase::Project,
    hooks: &[Hook::Script(&UnknownSystemFunction)],
    options: Some(parse_options),
};

struct Options {
    allow: Vec<String>,
}

fn parse_options(r: &OptionReader<'_>) -> Result<ParsedOptions, String> {
    Ok(Box::new(Options {
        allow: r.string_list("allow")?,
    }))
}

impl Options {
    /// Whether `path` or one of its parent paths is allowed.
    fn allows(&self, path: &str) -> bool {
        // Each `i` is the offset of a `.` from `match_indices`.
        let prefixes = path
            .match_indices('.')
            .map(|(i, _)| path.split_at(i).0)
            .chain(std::iter::once(path))
            .collect::<Vec<_>>();
        prefixes
            .iter()
            .any(|p| self.allow.iter().any(|pattern| wildcard_match(pattern, p)))
    }
}

struct UnknownSystemFunction;

impl ScriptRule for UnknownSystemFunction {
    fn check_script(&self, cx: &mut Checker<'_, '_>, unit: &ScriptUnit<'_, '_>) {
        let Some(model) = semantic(cx, unit) else {
            return;
        };
        let options: &Options = cx.options();
        let strict = cx.strict();
        let version = cx.ignition_version();
        let mut found = Vec::new();
        let mut check = |path: &str, range| {
            let Some((parent, name)) = path.rsplit_once('.') else {
                return;
            };
            // Dunder attributes (`__name__`, `__dict__`) are Python's.
            if name.starts_with("__") {
                return;
            }
            // Only members of packages are checked: what follows a
            // function, constant or object is not the API's.
            if parent != "system"
                && !matches!(version.system_member(parent), Some(Member::Package(_)))
            {
                return;
            }
            if options.allows(path) {
                return;
            }
            if version.system_member(path).is_some() {
                // A new namespace gets one warning, not one per segment.
                if let Some((yes, no)) =
                    crate::rules::helpers::patch_difference(version.member_history(path), |m| {
                        Some(m.is_some())
                    })
                    && (parent == "system" || no.system_member(parent).is_some())
                {
                    found.push((range, format!(
                        "`{path}` is available in Ignition {yes} but missing in {no}. Set ignition-version to your gateway release"
                    ), true));
                }
                return;
            }
            if let Some((yes, _)) = crate::rules::helpers::patch_difference(
                version.family().member_history(path),
                |m| Some(m.is_some()),
            ) {
                found.push((
                    range,
                    format!(
                        "`{path}` does not exist in Ignition {version}. It is available in {yes}"
                    ),
                    false,
                ));
                return;
            }
            let names: Vec<&str> = version
                .system_members(parent)
                .map(|m| member_name(&m))
                .filter(|n| !n.starts_with("__"))
                .collect();
            let suggestion = closest(name, names.iter().copied()).filter(|s| is_near_miss(name, s));
            let what = if parent == "system" {
                format!("is not a scripting package of Ignition {version}")
            } else {
                format!("does not exist in Ignition {version}")
            };
            let message = match suggestion {
                Some(s) => format!("`{path}` {what}; did you mean `{parent}.{s}`?"),
                None if strict || version.known_on_another_line(path) => format!(
                    "`{path}` {what} (if a module on your gateways adds it, list it in `allow`)"
                ),
                None => return,
            };
            found.push((range, message, false));
        };

        // An imported name can be called without an attribute expression.
        // Check a shared module prefix just once, even with multiple aliases.
        let mut import = |module: &Identifier, names: &[Alias]| {
            let mut parts = module.as_str().split('.');
            if !matches!(parts.next(), Some("system" | "fpmi")) {
                return;
            }
            let mut path = String::from("system");
            for part in parts {
                path.push('.');
                path.push_str(part);
                check(&path, module.range);
                if !matches!(version.system_member(&path), Some(Member::Package(_))) {
                    return;
                }
            }
            for alias in names {
                if alias.name.as_str() != "*" {
                    check(&format!("{path}.{}", alias.name.as_str()), alias.name.range);
                }
            }
        };
        walk_stmts(&unit.parsed.module.body, &mut |stmt| match stmt {
            Stmt::Import(s) => {
                for alias in &s.names {
                    import(&alias.name, &[]);
                }
            }
            Stmt::ImportFrom(s) if s.level == 0 => {
                if let Some(module) = &s.module {
                    import(module, &s.names);
                }
            }
            _ => {}
        });
        walk_exprs(&unit.parsed.module.body, &mut |e| {
            let Expr::Attribute(a) = e else { return };
            if a.ctx != ExprContext::Load {
                return;
            }
            let Some(path) = system_path(model, e) else {
                return;
            };
            check(&path, a.range);
        });
        let warning = cx.severity().min(Severity::Warning);
        for (range, message, partial) in found {
            let finding = report(cx, unit, range, message);
            if partial {
                finding.severity(warning);
            }
        }
    }
}

/// Whether `name` is plausibly a misspelling of `candidate`: the same name
/// in other letter case, one edit away for names of four or more
/// characters, or two edits away for names of eight or more.
fn is_near_miss(name: &str, candidate: &str) -> bool {
    let distance = levenshtein(&name.to_ascii_lowercase(), &candidate.to_ascii_lowercase());
    let len = name.chars().count();
    distance == 0 || (len >= 4 && distance <= 1) || (len >= 8 && distance <= 2)
}

fn member_name(member: &Member) -> &'static str {
    let path = member.path();
    path.rsplit('.').next().unwrap_or(path)
}

#[cfg(test)]
mod tests {
    use crate::rules::script::testing::*;

    #[test]
    fn unknown_members_of_known_packages() {
        let d = lint_module(
            "SCR201",
            "def f():\n    return system.tag.readBlockng(['a'])\n",
        );
        assert_eq!(flagged(&d), ["system.tag.readBlockng"]);
        assert_eq!(
            messages(&d),
            [
                "`system.tag.readBlockng` does not exist in Ignition 8.3; did you mean `system.tag.readBlocking`?"
            ]
        );
        // No near miss: possibly added by a module, reported in strict
        // mode only.
        let f = library("m", "x = system.db.frobnicate\n");
        assert!(f.lint(&["SCR201"]).is_empty());
        assert_eq!(
            messages(&f.lint_strict(&["SCR201"])),
            [
                "`system.db.frobnicate` does not exist in Ignition 8.3 (if a module on your gateways adds it, list it in `allow`)"
            ]
        );
    }

    #[test]
    fn known_members_and_what_follows_them() {
        let code = "a = system.tag.readBlocking(['x'])[0].value\nb = system.db.INTEGER\nc = system.net.httpClient().get('u')\nd = system.util.getLogger('x').infof('a')\ne = system.perspective.workstation.exit\nf = system.tag.__name__\ng = system.bacnet.enumerated\n";
        assert!(lint_module("SCR201", code).is_empty());
    }

    #[test]
    fn imported_members_respect_the_version() {
        for code in [
            "from system.config import getActiveMode as mode\nmode()\n",
            "from system import config as cfg\ncfg.getActiveMode()\n",
            "import system.config as cfg\ncfg.getActiveMode()\n",
            "from system.config import getActiveMode, getResources\n",
            "from fpmi.config import getActiveMode\n",
        ] {
            let f = library("m", code);
            for (target, severity) in [
                ("8.3.3", crate::diagnostic::Severity::Error),
                ("8.3", crate::diagnostic::Severity::Warning),
            ] {
                let d = f.lint_target(target, &["SCR201"]);
                assert_eq!(d.len(), 1, "{code} {target}");
                assert!(d[0].message.contains("system.config"));
                assert_eq!(d[0].severity, severity);
            }
            assert!(f.lint_target("8.3.8", &["SCR201"]).is_empty());
        }
        let f = library("m", "from .system import config\n");
        assert!(f.lint_target("8.3.3", &["SCR201"]).is_empty());
    }

    #[test]
    fn aliases_and_fpmi() {
        let code = "import system.util\ndb = system.db\nfrom system import tag as t\ndef f():\n    db.runQery('q')\n    t.raed(['a'])\n    fpmi.gui.messageBx('m')\n    system.util.getLoger('x')\n";
        let d = lint_module("SCR201", code);
        assert_eq!(
            flagged(&d),
            [
                "db.runQery",
                "t.raed",
                "fpmi.gui.messageBx",
                "system.util.getLoger"
            ]
        );
        assert!(messages(&d)[2].contains("`system.gui.messageBx`"));
    }

    #[test]
    fn local_system_is_not_the_api() {
        let code = "def f(system):\n    return system.tag.nope\ndef g():\n    system = Thing()\n    return system.db.nope\n";
        assert!(lint_module("SCR201", code).is_empty());
    }

    #[test]
    fn stores_are_not_checked() {
        assert!(lint_module("SCR201", "system.util.myHelper = 1\n").is_empty());
    }

    #[test]
    fn unknown_top_level_packages() {
        // Possibly a third-party module: silent by default.
        assert!(lint_module("SCR201", "x = system.mes.getThing()\n").is_empty());
        // Near misses of known packages are reported.
        let d = lint_module(
            "SCR201",
            "x = system.Tag.readBlocking\ny = system.datset.toDataSet\nz = system.dtabase\nw = system.tga\n",
        );
        assert_eq!(flagged(&d), ["system.Tag", "system.datset"]);
        assert!(messages(&d)[0].ends_with("did you mean `system.tag`?"));
        // Strict mode reports them all.
        let d = library("m", "x = system.mes.getThing()\n").lint_strict(&["SCR201"]);
        assert_eq!(flagged(&d), ["system.mes"]);
    }

    #[test]
    fn allow_option() {
        let f = library(
            "m",
            "a = system.Mes.x\nb = system.util.companyHelper()\nc = system.util.getLoger\nd = system.util.getLogge\n",
        );
        let d = f.lint_with(&[(
            "SCR201",
            r#"allow = ["system.Mes", "system.util.company*", "system.util.getLogge"]"#,
        )]);
        assert_eq!(flagged(&d), ["system.util.getLoger"]);
    }

    #[test]
    fn every_location() {
        assert_eq!(
            flagged_everywhere("SCR201", "\tx \u{3d} system.date.addDay(d, 1)"),
            ["system.date.addDay"]
        );
        let d =
            gateway_message("def handleMessage(payload):\n\tsystem.util.sendMesage('p', 'm')\n")
                .lint(&["SCR201"]);
        assert_eq!(flagged(&d), ["system.util.sendMesage"]);
        let d = session_event("def onStartup(session):\n\tsystem.perspective.navigat('/')\n")
            .lint(&["SCR201"]);
        assert_eq!(flagged(&d), ["system.perspective.navigat"]);
        let d = tag_event("\tsystem.tag.writeBlockin(['a'], [1])").lint(&["SCR201"]);
        assert_eq!(decoded_flagged(&d), ["system.tag.writeBlockin"]);
        let d = webdev("def doGet(request, session):\n\treturn system.util.jsonEncod({})\n")
            .lint(&["SCR201"]);
        assert_eq!(flagged(&d), ["system.util.jsonEncod"]);
    }

    #[test]
    fn json_escaped_scripts_point_at_the_exact_bytes() {
        let f = view(
            ViewScript::Action,
            "\tx \u{3d} '<&>'\n\tsystem.tag.raed(['a'])",
        );
        let d = f.lint(&["SCR201"]);
        assert_eq!(d.len(), 1);
        assert_eq!(d[0].range.slice(d[0].file.text()), "system.tag.raed");
    }

    #[test]
    fn unparsable_scripts_are_left_to_syntax_error() {
        assert!(lint_module("SCR201", "x = system.tag.nope(\n").is_empty());
    }
}
