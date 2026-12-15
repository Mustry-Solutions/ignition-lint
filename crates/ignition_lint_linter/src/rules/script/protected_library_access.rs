//! SCR308 protected-library-access.

use ignition_lint_project::LibraryLookup;
use ignition_lint_project::model::ModelData;
use ignition_lint_python::ast::{Expr, Stmt};
use ignition_lint_python_semantic::UnboundNames;
use ignition_lint_text::{Ranged, TextRange};

use crate::checker::Checker;
use crate::diagnostic::Severity;
use crate::options::OptionReader;
use crate::registry::{Category, OptionMeta, OptionType, RuleMeta};
use crate::rule::{Hook, ParsedOptions, Phase, RuleImpl, ScriptRule, ScriptUnit};
use crate::rules::helpers::wildcard_match;
use crate::rules::refs::unknown_library_member::resolve_for_findings;
use crate::rules::script::{report, semantic, walk_exprs, walk_stmts};
use crate::script_facts::calls::qualified;

pub static META: RuleMeta = RuleMeta {
    code: "SCR308",
    name: "protected-library-access",
    category: Category::Script,
    default_severity: Severity::Warning,
    default_enabled: false,
    summary: "Script uses a `_private` name of another project library module",
    explanation: r#"## What it does

Reports an attribute access `module._name` where `module` is a module
of the project script library (its own or an inherited one) and `_name`
starts with an underscore, from any script other than that module's own
code: another library module, a Perspective script, a gateway or
session event, a WebDev handler. It is pylint's `protected-access`
(W0212), resolved against the project library, so it reports only
module objects, never objects whose type it would have to guess.

The module is found the way `REF002` finds it: the full dotted path
(`shop.orders.repo._insert(x)`), an alias or import of the module
(`repo = shop.orders.repo`, `from shop.orders import repo`), or a path
through another library module's import (`m0.repo._insert` when `m0`
does `from shop.orders import repo`). Reading, assigning and deleting
the name are all reported. The finding is on the private name.

A name is private when it starts with `_` and is not `_` itself or a
special name (`__name__`). This is pylint's definition, so a name with
two leading underscores and no trailing ones (`shop.orders.repo.__secret`)
is private too and is reported: at module level Python does not mangle
it, and the underscores mark it as internal all the same. Inside a class
body (and the methods in it) Python mangles it to `_Class__secret`,
another name, so it is not reported there.

Not reported:

* the module's own code, also when it names itself by its full path;
* a private module in a package (`shop._internal.f()`): a package
  folder has no code of its own, so this rule has no module to compare
  with;
* private attributes of what a module holds (`shop.orders.repo.Repo._cache`)
  and `getattr(shop.orders.repo, '_insert')`;
* `from shop.orders.repo import _insert` (the import itself; uses of the
  imported name are not attribute accesses either);
* a name that may not be the library: a parameter, local variable or
  import that shadows the package name, a name bound more than one way,
  a path through a star import or another import that may lead to more
  than one place, or a path a script of the project assigns
  (`shop.orders.repo = other`);
* scripts of modules listed in `allow`.

Code in a child module that uses its parent module's private name
(`shop.orders._x` from `shop.orders.service`) is reported: the parent is
another module, as pylint sees it. (A folder with its own `code.py` hides
the modules below it anyway; see `SCR304`.)

## Why is this bad?

A leading underscore is the Python convention for "internal to this
module". Ignition finds library modules by their full dotted path,
without imports, so nothing stops a script elsewhere from calling the
helper; the convention is all that marks it. When the module changes
or removes the helper, every outside caller breaks without warning.
Call a public function of the module instead, make the helper public
(drop the underscore), or keep a copy of the helper where it is used.

## Example

```python
# shop/orders/service/code.py
def place(order):
	shop.orders.repo._insert(order)
```

Use instead:

```python
# shop/orders/service/code.py
def place(order):
	shop.orders.repo.insert(order)
```

## Options

* `allow` (default `[]`): dotted paths of library modules whose scripts
  may use other modules' private names, as globs over the module path
  (`*` matches any characters including dots, `?` one character). Test
  code commonly does: `allow = ["tests.*"]` covers every module below
  the `tests` package. Scripts that are not library modules (views,
  events, WebDev) are never allowed. A pattern that can never match a
  dotted module path (`tests/*`, an empty part such as `tests.`, a
  character other than letters, digits, `_`, `.`, `*` and `?`) is a
  configuration error.
"#,
    options: &[OptionMeta {
        name: "allow",
        ty: OptionType::StringList,
        default: "[]",
        description: "Library module paths (wildcards `*`, `?`) whose scripts may use other modules' private names.",
    }],
    ..RuleMeta::DEFAULT
};

pub static RULE: RuleImpl = RuleImpl {
    meta: &META,
    phase: Phase::Project,
    hooks: &[Hook::Script(&ProtectedLibraryAccess)],
    options: Some(parse_options),
};

struct Options {
    allow: Vec<String>,
}

fn parse_options(r: &OptionReader<'_>) -> Result<ParsedOptions, String> {
    let allow = r.string_list("allow")?;
    if let Some(p) = allow.iter().find(|p| !can_match_module_path(p)) {
        let dotted = p.replace(['/', '\\'], ".");
        let hint = if dotted != *p && can_match_module_path(&dotted) {
            format!("; use `{dotted}`")
        } else {
            String::new()
        };
        return Err(format!(
            "`allow` pattern `{p}` can never match a library module path: module paths are dotted names such as `tests.orders`, with wildcards `*` and `?`{hint}"
        ));
    }
    Ok(Box::new(Options { allow }))
}

/// Whether glob `pattern` can match some dotted module path: segments of
/// `[_a-zA-Z][_a-zA-Z0-9]*` (`is_valid_module_path`) joined by dots. Dots in
/// the pattern are literal, so every part between them starts a segment
/// (and cannot start with a digit), and a part without a wildcard is a
/// whole segment and must be a valid name; no part may be empty.
fn can_match_module_path(pattern: &str) -> bool {
    pattern.split('.').all(|part| {
        let valid = |c: char| c == '_' || c.is_ascii_alphanumeric();
        let first = part.chars().next();
        if part.contains(['*', '?']) {
            first.is_some_and(|c| !c.is_ascii_digit())
                && part.chars().all(|c| c == '*' || c == '?' || valid(c))
        } else {
            first.is_some_and(|c| c == '_' || c.is_ascii_alphabetic()) && part.chars().all(valid)
        }
    })
}

struct ProtectedLibraryAccess;

/// pylint's `is_attr_protected`: a leading underscore, not `_` itself,
/// not a special name.
fn is_private(name: &str) -> bool {
    name.starts_with('_') && name != "_" && !(name.starts_with("__") && name.ends_with("__"))
}

impl ScriptRule for ProtectedLibraryAccess {
    fn check_script(&self, cx: &mut Checker<'_, '_>, unit: &ScriptUnit<'_, '_>) {
        let Some((index, project)) = cx.project_index() else {
            return;
        };
        // The library module this script is, if any; embedded and event
        // scripts are never the module whose name they use.
        let own = match cx.data() {
            ModelData::Library(l) => {
                let allow = &cx.options::<Options>().allow;
                if allow.iter().any(|p| wildcard_match(p, &l.module_path)) {
                    return;
                }
                cx.resource().map(|r| r.id)
            }
            _ => None,
        };
        let Some(model) = semantic(cx, unit) else {
            return;
        };
        let library = index.library(project);
        // Jython mangles `x.__name` in a class body to `x._Class__name`
        // (unless the class name is only underscores).
        let mut class_bodies: Vec<TextRange> = Vec::new();
        walk_stmts(&unit.parsed.module.body, &mut |s| {
            if let Stmt::ClassDef(c) = s
                && !c.name.as_str().trim_start_matches('_').is_empty()
                && let (Some(first), Some(last)) = (c.body.first(), c.body.last())
            {
                class_bodies.push(TextRange::new(first.range().start(), last.range().end()));
            }
        });
        let mut found = Vec::new();
        walk_exprs(&unit.parsed.module.body, &mut |e| {
            let Expr::Attribute(a) = e else { return };
            if !is_private(&a.attr.id) {
                return;
            }
            if a.attr.id.starts_with("__") && class_bodies.iter().any(|r| r.contains_range(a.range))
            {
                return;
            }
            let Some(prefix) = qualified(model, &a.value, UnboundNames::Reject) else {
                return;
            };
            let root = prefix.split('.').next().unwrap_or("");
            if !library.is_global(root) {
                return;
            }
            if let LibraryLookup::Module { resource, .. } =
                resolve_for_findings(index, project, &prefix)
                && Some(resource) != own
            {
                found.push((a.attr.range, a.attr.id.to_string(), resource));
            }
        });
        for (range, name, resource) in found {
            let module = cx.workspace().resource(resource).path.replace('/', ".");
            report(
                cx,
                unit,
                range,
                format!(
                    "`{name}` is a private name of library module `{module}`; use it only there, or make it public"
                ),
            );
        }
    }
}

#[cfg(test)]
mod tests {
    use crate::rules::script::testing::{
        ViewScript, decoded_flagged, flagged, flagged_everywhere, gateway_timer, library, messages,
        view, webdev, with_library,
    };
    use crate::rules::test_support::Fixture;

    const REPO: &str = "import json\nLIMIT = 3\n_cache = {}\ndef insert(row):\n\treturn _insert(row)\ndef _insert(row):\n\treturn row\nclass Repo(object):\n\t_rows = []\n";

    /// A project with `shop/orders/repo` and the module under test at
    /// `path`.
    fn project(path: &str, code: &str) -> Fixture {
        with_library(library("shop/orders/repo", REPO), path, code)
    }

    fn findings_in(f: &Fixture, module: &str, options: &str) -> Vec<String> {
        let suffix = format!("{module}/code.py");
        let d: Vec<_> = f
            .lint_with(&[("SCR308", options)])
            .into_iter()
            .filter(|d| d.file.path().ends_with(&suffix))
            .collect();
        flagged(&d)
    }

    #[test]
    fn full_paths_aliases_and_imports_of_another_module() {
        let f = project(
            "shop/orders/service",
            "import shop.orders.repo as r\nfrom shop.orders import repo\ndef place(o):\n\tshop.orders.repo._insert(o)\n\tshop.orders.repo._cache['k'] = o\n\tdel shop.orders.repo._cache\n\tshop.orders.repo._cache = {}\n\tr._insert(o)\n\trepo._insert(o)\n\tq = shop.orders.repo\n\tq._insert(o)\n\tshop.orders.repo.insert(o)\n\tshop.orders.repo.LIMIT\n",
        );
        let d = f.lint(&["SCR308"]);
        assert_eq!(
            flagged(&d),
            [
                "_insert", "_cache", "_cache", "_cache", "_insert", "_insert", "_insert"
            ]
        );
        assert_eq!(
            messages(&d)[0],
            "`_insert` is a private name of library module `shop.orders.repo`; use it only there, or make it public"
        );
    }

    /// The module's own code may use its private names, also through its
    /// full path or another module's import of it.
    #[test]
    fn own_module_is_silent() {
        let f = library(
            "shop/orders/repo",
            "def _insert(row):\n\treturn row\ndef insert(row):\n\t_insert(row)\n\tshop.orders.repo._insert(row)\n\tm0.repo._insert(row)\n",
        );
        let f = with_library(f, "m0", "from shop.orders import repo\n");
        assert!(f.lint(&["SCR308"]).is_empty());
    }

    /// A path through another library module's import ends in the
    /// import's target, whose private name it is.
    #[test]
    fn paths_through_library_imports() {
        let f = project("app/main", "def go():\n\tm0.repo._insert(1)\n\tm0._own()\n");
        let f = with_library(
            f,
            "m0",
            "from shop.orders import repo\ndef _own():\n\tpass\n",
        );
        assert_eq!(findings_in(&f, "app/main", ""), ["_insert", "_own"]);
        let d = f.lint(&["SCR308"]);
        assert!(messages(&d)[0].contains("`shop.orders.repo`"));
    }

    /// Names that may not be the library, and attributes that are not
    /// module-level private names of a library module.
    #[test]
    fn not_reported() {
        for code in [
            // Shadowed package name: parameter, local, import, mixed.
            "def go(shop):\n\tshop.orders.repo._insert(1)\n",
            "def go():\n\tshop = object()\n\tshop.orders.repo._insert(1)\n",
            "import json as shop\nshop.orders.repo._insert(1)\n",
            "if x:\n\tshop = None\nshop.orders.repo._insert(1)\n",
            // Not private, special, or `_` itself.
            "shop.orders.repo.insert(1)\nshop.orders.repo.__name__\nshop.orders.repo._\n",
            // Below a module-level name, or not an attribute access.
            "shop.orders.repo.Repo._rows\nshop.orders.repo.json._default_encoder\ngetattr(shop.orders.repo, '_insert')\n",
            "from shop.orders.repo import _insert\n_insert(1)\n",
            // A private module in a package: the package has no code.
            "shop._internal.f()\n",
            // Not the library at all.
            "other._x\nsystem.util._y\n",
        ] {
            let f = project("app/main", code);
            let f = with_library(f, "shop/_internal", "def f():\n\tpass\n");
            assert!(
                findings_in(&f, "app/main", "").is_empty(),
                "{code}: {:?}",
                findings_in(&f, "app/main", "")
            );
        }
    }

    /// `__name` is private as well (pylint reports it too), except in a
    /// class body, where Jython reads `_C__secret` instead.
    #[test]
    fn double_underscore_names_are_private() {
        let f = project(
            "app/main",
            "shop.orders.repo.__secret\nclass C(shop.orders.repo.__base):\n\tx = shop.orders.repo.__secret\n\tdef f(self):\n\t\treturn shop.orders.repo.__secret, shop.orders.repo._insert\nclass __(object):\n\ty = shop.orders.repo.__secret\n",
        );
        assert_eq!(
            flagged(&f.lint(&["SCR308"])),
            ["__secret", "__base", "_insert", "__secret"]
        );
    }

    /// A module whose names are dynamic is still a module, so its private
    /// names are reported; a path that continues through a star import
    /// or a module path a script assigns may lead anywhere, so nothing
    /// is reported there.
    #[test]
    fn dynamic_paths_and_stored_modules() {
        let f = project("app/main", "dyn.star._x\nm0.repo._insert(1)\n");
        let f = with_library(f, "dyn/star", "from java.util import *\n");
        let f = with_library(f, "m0", "from m1 import *\n");
        let f = with_library(f, "m1", "from shop.orders import repo\n");
        assert_eq!(findings_in(&f, "app/main", ""), ["_x"]);
        let f = project("app/main", "shop.orders.repo._insert(1)\n");
        let f = with_library(f, "app/setup", "shop.orders.repo = None\n");
        assert_eq!(findings_in(&f, "app/main", ""), Vec::<String>::new());
    }

    /// A child module that uses its parent module's private name is
    /// another module: reported, as pylint would.
    #[test]
    fn child_module_of_a_module_is_reported() {
        let f = with_library(
            library("shop/orders", "def _x():\n\tpass\n"),
            "shop/orders/service",
            "def go():\n\tshop.orders._x()\n",
        );
        assert_eq!(findings_in(&f, "shop/orders/service", ""), ["_x"]);
    }

    #[test]
    fn allow_option() {
        let code = "def go():\n\tshop.orders.repo._insert(1)\n";
        let f = project("tests/orders/repo_test", code);
        let f = with_library(f, "tests", code);
        let f = with_library(f, "testsuite/a", code);
        let f = with_library(f, "app/main", code);
        let allow = r#"allow = ["tests.*"]"#;
        assert!(findings_in(&f, "tests/orders/repo_test", allow).is_empty());
        // The glob matches the module path: `tests.*` is below `tests`.
        assert_eq!(findings_in(&f, "tests", allow), ["_insert"]);
        assert_eq!(findings_in(&f, "testsuite/a", allow), ["_insert"]);
        assert_eq!(findings_in(&f, "app/main", allow), ["_insert"]);
        assert_eq!(findings_in(&f, "tests/orders/repo_test", ""), ["_insert"]);
        // Scripts that are not library modules are never allowed.
        let f = with_library(
            view(ViewScript::Action, "\tshop.orders.repo._insert(1)"),
            "shop/orders/repo",
            REPO,
        );
        let d = f.lint_with(&[("SCR308", r#"allow = ["*"]"#)]);
        assert_eq!(decoded_flagged(&d), ["_insert"]);
    }

    /// Patterns that can never match a dotted module path are errors; a
    /// slash form gets the dotted form as a hint.
    #[test]
    fn allow_patterns_that_never_match_are_errors() {
        use crate::options::OptionReader;
        use crate::rules::test_support::options_from_toml;
        let parse = |toml: &str| {
            let values = options_from_toml(toml);
            super::parse_options(&OptionReader::new(&super::META, &values)).map(|_| ())
        };
        for ok in [
            "",
            r#"allow = []"#,
            r#"allow = ["tests.*", "tests", "*_test", "app.?ests.x1", "_x.y", "*"]"#,
        ] {
            assert!(parse(ok).is_ok(), "{ok}");
        }
        let error = parse(r#"allow = ["tests.*", "tests/*"]"#).unwrap_err();
        assert!(error.contains("`tests/*`"), "{error}");
        assert!(error.ends_with("; use `tests.*`"), "{error}");
        assert!(
            parse(r#"allow = ["tests\\orders"]"#)
                .unwrap_err()
                .ends_with("; use `tests.orders`")
        );
        for bad in [
            "", "tests.", ".tests", "tests..x", "1tests", "tests.1x", "tests-x", "tests x",
            "/tests/*", "1*", "tests.1*", "tests.2?",
        ] {
            let error = parse(&format!("allow = [{bad:?}]")).unwrap_err();
            assert!(error.contains("can never match"), "{bad}: {error}");
        }
        // `/tests/*` has no valid dotted form (`.tests.*`): no hint.
        assert!(
            !parse(r#"allow = ["/tests/*"]"#)
                .unwrap_err()
                .contains("use `")
        );
    }

    /// Embedded scripts are never the module: every location reports, at
    /// the private name inside the JSON string.
    #[test]
    fn every_location() {
        // `flagged_everywhere` lints a view per script kind and a library
        // module `m`: none has a `shop` library here, so add it per kind.
        for kind in [
            ViewScript::Action,
            ViewScript::Transform,
            ViewScript::Change,
            ViewScript::Handler,
            ViewScript::Method,
        ] {
            let f = with_library(
                view(kind, "\tx = shop.orders.repo._insert(1)"),
                "shop/orders/repo",
                REPO,
            );
            assert_eq!(
                decoded_flagged(&f.lint(&["SCR308"])),
                ["_insert"],
                "{kind:?}"
            );
        }
        for f in [
            gateway_timer("def handleTimerEvent():\n\tshop.orders.repo._insert(1)\n"),
            webdev("def doGet(request, session):\n\treturn shop.orders.repo._insert(1)\n"),
        ] {
            let f = with_library(f, "shop/orders/repo", REPO);
            assert_eq!(flagged(&f.lint(&["SCR308"])), ["_insert"]);
        }
        // No library named `shop`: silent everywhere.
        assert!(flagged_everywhere("SCR308", "\tx = shop.orders.repo._insert(1)").is_empty());
    }

    /// Modules of an inherited project count; a name only a descendant
    /// project defines is not certain for the parent's scripts.
    #[test]
    fn inherited_libraries() {
        let f = Fixture::new()
            .file(
                "projects/base/project.json",
                r#"{"title": "base", "enabled": true, "inheritable": true}"#,
            )
            .resource(
                "projects/base/ignition/script-python/core/repo",
                &[(
                    "code.py",
                    "def _insert(x):\n\treturn x\ndef go():\n\tcore.child._only()\n",
                )],
            )
            .file(
                "projects/p/project.json",
                r#"{"title": "p", "parent": "base", "enabled": true, "inheritable": false}"#,
            )
            .resource(
                "projects/p/ignition/script-python/core/child",
                &[("code.py", "def _only():\n\tcore.repo._insert(1)\n")],
            );
        let d = f.lint(&["SCR308"]);
        assert_eq!(flagged(&d), ["_insert"]);
        assert!(d[0].file.path().ends_with("core/child/code.py"));
    }
}
