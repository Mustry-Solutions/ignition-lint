//! TAG008 parent-folder-as-provider.

use ignition_lint_expression::{Reference, TagPath};
use ignition_lint_project::ExpressionKind;
use ignition_lint_project::model::ModelData;
use ignition_lint_project::script::Owner;
use ignition_lint_project::tags::{Tag, TagFolder};
use ignition_lint_project::{EmbeddedExpression, FileId};
use ignition_lint_text::{TextEdit, TextRange, TextSize};

use crate::checker::Checker;
use crate::diagnostic::{Fix, Severity};
use crate::registry::{Category, FixAvailability, FixSafety, RuleMeta};
use crate::rule::{ExpressionRule, Hook, Phase, RuleImpl};
use crate::rules::tag::udt_member;

pub static META: RuleMeta = RuleMeta {
    code: "TAG008",
    name: "parent-folder-as-provider",
    category: Category::Tag,
    default_severity: Severity::Error,
    default_enabled: true,
    fix: FixAvailability::Sometimes,
    fix_safety: FixSafety::Unsafe,
    summary: "`{[..]X}` in a tag expression names a provider `..`, not the parent folder",
    explanation: r#"## What it does

Checks the `{...}` tag references of expression tags (the `expression`
of a tag or UDT member) for the provider part `[..]`, as in `{[..]X}`
or `{[..]/X}`.

Ignition reads `[..]` as a tag provider named `..`, not as "one folder
up": the tag reads `Bad_NotFound` with the message
`Unknown provider. [..]`. One folder up is `[.]` (the folder of the
tag) followed by `..`: `{[.]../X}`. Verified on Ignition 8.3.3 and
8.3.11, for an expression tag in a plain folder and for a member of a
UDT definition. Spaces and tabs just inside the braces are ignored,
so `{ [..]X }` has the same problem.

Only tags that evaluate their expression are checked: tags with
`valueSource` `expr`. A UDT member, or a member override in a UDT
instance, that does not set `valueSource` takes it from the UDT
definitions (the instance's definition, its parent definitions and the
definitions of the nested instances the member lies in); it is checked
when they set `expr`. It is not checked when no definition sets it, they
disagree, a definition is missing or defined in more than one collection
of the gateway, the value is not a string, or the definitions form a cycle
or nest deeper than 32. A tag outside UDTs that does not set
`valueSource` is not checked either.

Not checked, because only expression tags were verified: derived tag
expressions, tag and alarm properties bound to an expression, `tag("...")`
calls, Perspective bindings and script paths. `unknown-tag-path`
(`TAG003`) does not report `[..]` paths, so the two rules never report
the same reference.

## Why is this bad?

The expression tag never gets a value: it reads `Bad_NotFound`, and so
does everything bound to it.

## Example

An expression tag in `Line/Motor`, reading `Line/Speed`:

```json
{"name": "Doubled", "tagType": "AtomicTag", "valueSource": "expr", "expression": "{[..]Speed} * 2"}
```

Use instead:

```json
{"name": "Doubled", "tagType": "AtomicTag", "valueSource": "expr", "expression": "{[.]../Speed} * 2"}
```

## Fix

Unsafe, because it changes what the tag reads (from `Bad_NotFound` to the
value of the tag one folder up, which is what the reference most likely
meant): replaces `[..]`, or `[..]/`, with `[.]../`, so `{[..]X}` and
`{[..]/X}` become `{[.]../X}`, the form verified on the gateway. It is
offered only when the path's first name follows directly. Not when the
path names no tag after `[..]`, goes further up with `..`
(`{[..]../X}`, where the intended folder is unclear), uses another
separator (`{[..]\X}`, `{[..]//X}`, whose rewritten forms were not
verified), or when the JSON string escapes a character of the replaced
text.
"#,
    ..RuleMeta::DEFAULT
};

pub static RULE: RuleImpl = RuleImpl {
    meta: &META,
    phase: Phase::Project,
    hooks: &[Hook::Expression(&ParentFolderAsProvider)],
    options: None,
};

struct ParentFolderAsProvider;

const MESSAGE: &str = "`[..]` names a provider called `..`, not the parent folder; write \
                       `{[.]../X}` for a tag one folder up";

impl ExpressionRule for ParentFolderAsProvider {
    fn check_expression(&self, cx: &mut Checker<'_, '_>, e: &EmbeddedExpression<'_>) {
        if e.kind != ExpressionKind::TagExpression {
            return;
        }
        let (ModelData::Tags(folder), Owner::Tag(id)) = (cx.data(), e.owner) else {
            return;
        };
        let tag = folder.tag(id);
        if !evaluates_expression(cx, folder, tag) {
            return;
        }
        let file = tag.file;
        for (_, reference) in e.references() {
            let Reference::Tag(path) = reference else {
                continue;
            };
            let Some(source) = &path.source else {
                continue;
            };
            if source.text != ".." || !path.is_valid() {
                continue;
            }
            // The source range excludes the brackets.
            let one = TextSize::from(1u32);
            let brackets = TextRange::new(source.range.start() - one, source.range.end() + one);
            let fix = fix(cx, file, e, &path, brackets);
            let report = cx
                .report_expression(file, e, brackets, MESSAGE)
                .node_path(&e.node_path);
            if let Some(fix) = fix {
                report.fix(fix);
            }
        }
    }
}

/// Whether the tag's value source is `expr`: its own `valueSource`, or for
/// a UDT member that does not set one, the one the definitions agree on.
/// False when that cannot be decided.
fn evaluates_expression(cx: &Checker<'_, '_>, folder: &TagFolder<'_>, tag: &Tag<'_>) -> bool {
    let is_expr = |s: &str| s.eq_ignore_ascii_case("expr");
    if let Some(own) = tag.value.get("valueSource") {
        return own.as_str().is_some_and(is_expr);
    }
    let (Some(index), Some(resource)) = (cx.index(), cx.resource().map(|r| r.id)) else {
        return false;
    };
    let Some((type_id, member)) = udt_member(folder, tag) else {
        return false;
    };
    index
        .udt_member_value_source(resource, folder.provider, type_id, member)
        .flatten()
        .is_some_and(|s| is_expr(&s))
}

/// Replaces `[..]`, or `[..]/`, with `[.]../`, when the path's first name
/// follows directly, it is not `..`, and the replaced text is written in
/// the file as it is decoded.
fn fix(
    cx: &Checker<'_, '_>,
    file: FileId,
    e: &EmbeddedExpression<'_>,
    path: &TagPath,
    brackets: TextRange,
) -> Option<Fix> {
    let first = path.components.first()?;
    if first.text == ".." {
        return None;
    }
    let after = (brackets.end() - path.range.start()).to_usize();
    let end = if path.raw.as_bytes().get(after) == Some(&b'/') {
        brackets.end() + TextSize::from(1u32)
    } else {
        brackets.end()
    };
    // Anything else between `]` and the name (`\`, a second `/`, a line
    // break) would give a form the gateway check did not cover.
    if end != first.range.start() {
        return None;
    }
    let replaced = TextRange::new(brackets.start(), end);
    let decoded = replaced.get(e.text())?;
    let in_file = e.file_range(replaced);
    if in_file.get(cx.file(file)?.text())? != decoded {
        return None;
    }
    Some(Fix::unsafe_edit(
        format!("Replace `{decoded}` with `[.]../`"),
        cx.file_edits(file, vec![TextEdit::replace(in_file, "[.]../")]),
        "the tag reads the tag one folder up instead of `Bad_NotFound`",
    ))
}

#[cfg(test)]
mod tests {
    use crate::rules::tag::fixtures::*;
    use crate::rules::test_support::*;

    // Expected behaviour verified on Ignition 8.3.3 and 8.3.11: `{[..]X}`
    // and `{[..]/X}` read `Bad_NotFound("Unknown provider. [..]")`,
    // `{[.]../X}` reads X one folder up, in a UDT definition member and in
    // a plain folder.

    fn expression_tag(name: &str, expression: &str) -> String {
        format!(
            r#"{{"name": "{name}", "tagType": "AtomicTag", "valueSource": "expr", "expression": {}}}"#,
            serde_json::to_string(expression).expect("string")
        )
    }

    fn folder(tags: &[String]) -> String {
        format!(
            r#"[{{"name": "Line", "tagType": "Folder", "tags": [
                {{"name": "Speed", "tagType": "AtomicTag", "valueSource": "memory"}},
                {{"name": "Motor", "tagType": "Folder", "tags": [{}]}}]}}]"#,
            tags.join(", ")
        )
    }

    fn tags_path(f: &Fixture) -> std::path::PathBuf {
        f.path("gw/core/ignition/tag-definition/default/tags.json")
    }

    #[test]
    fn provider_dot_dot_in_expression_tags() {
        let f = tags(
            gateway(),
            &folder(&[
                expression_tag("A", "{[..]Speed} * 2"),
                expression_tag("B", "{[..]/Speed}"),
                expression_tag("C", "{[.]../Speed} + {[.]Speed} + {[~]Line/Speed}"),
                expression_tag("D", "{[default]Line/Speed} + {Param}"),
                expression_tag("E", "if({[..]Speed.Quality} = 192, {[..]\\Speed}, 0)"),
            ]),
            "[]",
        );
        let d = f.lint(&["TAG008"]);
        assert_eq!(flagged(&d), vec!["[..]", "[..]", "[..]", "[..]"]);
        assert_eq!(
            d[0].message,
            "`[..]` names a provider called `..`, not the parent folder; write `{[.]../X}` for a \
             tag one folder up"
        );
        assert_eq!(
            d[0].node_path.as_deref(),
            Some("[default]Line/Motor/A.expression")
        );
    }

    #[test]
    fn padding_inside_braces_is_outside_the_tag_path() {
        let f = tags(
            gateway(),
            &folder(&[
                expression_tag("A", "{ [..]Speed } + {\t[..]/Speed} + { [.]../Speed }"),
                expression_tag("B", "{ [default]Line/Speed } + {  [default]Line/Nope\t}"),
                expression_tag("C", "{ [..]Speed.Quality.X}"),
            ]),
            "[]",
        );
        assert_eq!(flagged(&f.lint(&["TAG008"])), ["[..]", "[..]"]);
        assert_eq!(flagged(&f.lint(&["TAG003"])), ["[default]Line/Nope"]);
        let path = tags_path(&f);
        let original = std::fs::read_to_string(&path).expect("read");
        let fixed = f.fixed(&[("TAG008", "")], true, &path);
        assert_eq!(
            fixed,
            original
                .replace("{ [..]Speed }", "{ [.]../Speed }")
                .replace("[..]/Speed", "[.]../Speed")
        );
    }

    #[test]
    fn udt_definition_members() {
        let f = udts(
            gateway(),
            r#"[{"name": "Motor", "tagType": "UdtType", "tags": [
                {"name": "Speed", "tagType": "AtomicTag", "valueSource": "memory"},
                {"name": "Sub", "tagType": "Folder", "tags": [
                    {"name": "Doubled", "tagType": "AtomicTag", "valueSource": "expr", "expression": "{[..]Speed} * 2"},
                    {"name": "Ok", "tagType": "AtomicTag", "valueSource": "expr", "expression": "{[.]../Speed} * 2"}]}]}]"#,
        );
        let f = tags(
            f,
            "[]",
            r#"[{"name": "M1", "tagType": "UdtInstance", "typeId": "Motor",
                "tags": [{"name": "Sub", "tags": [{"name": "Ok", "expression": "{[..]/Speed} * 3"}]}]}]"#,
        );
        let d = f.lint(&["TAG008"]);
        assert_eq!(flagged(&d), vec!["[..]", "[..]"]);
    }

    /// `Base` sets the value source of its members; `Motor` inherits them;
    /// `Line` holds a `Motor` as `M`; `Mixed` overrides `M/Read`'s value
    /// source in its nested instance, so the definitions disagree.
    const UDTS: &str = r#"[
        {"name": "Base", "tagType": "UdtType", "tags": [
            {"name": "Speed", "tagType": "AtomicTag", "valueSource": "memory"},
            {"name": "Calc", "tagType": "AtomicTag", "valueSource": "expr", "expression": "0"},
            {"name": "Read", "tagType": "AtomicTag", "valueSource": "opc"},
            {"name": "Unset", "tagType": "AtomicTag"},
            {"name": "Bound", "tagType": "AtomicTag", "valueSource": {"bindType": "parameter", "binding": "{S}"}}]},
        {"name": "Motor", "tagType": "UdtType", "typeId": "Base", "tags": []},
        {"name": "Line", "tagType": "UdtType", "tags": [
            {"name": "M", "tagType": "UdtInstance", "typeId": "Motor"}]},
        {"name": "Mixed", "tagType": "UdtType", "tags": [
            {"name": "M", "tagType": "UdtInstance", "typeId": "Motor", "tags": [
                {"name": "Read", "valueSource": "expr"}]}]}]"#;

    fn override_member(instance: &str, type_id: &str, path: &[&str]) -> String {
        let mut tag = format!(
            r#"{{"name": "{}", "expression": "{{[..]Speed}}"}}"#,
            path[path.len() - 1]
        );
        for name in path[..path.len() - 1].iter().rev() {
            tag = format!(r#"{{"name": "{name}", "tags": [{tag}]}}"#);
        }
        format!(
            r#"{{"name": "{instance}", "tagType": "UdtInstance", "typeId": "{type_id}", "tags": [{tag}]}}"#
        )
    }

    #[test]
    fn overrides_take_the_value_source_from_the_definitions() {
        let instances = [
            override_member("Expr", "Motor", &["Calc"]),
            override_member("Nested", "Line", &["M", "Calc"]),
            override_member("Named", "[default]_types_/Motor", &["Calc"]),
            // The expression of these never runs, or may not.
            override_member("Opc", "Motor", &["Read"]),
            override_member("Memory", "Motor", &["Speed"]),
            override_member("Unset", "Motor", &["Unset"]),
            override_member("Bound", "Motor", &["Bound"]),
            override_member("Disagree", "Mixed", &["M", "Read"]),
            override_member("NoType", "Missing", &["Calc"]),
            override_member("Placeholder", "{T}", &["Calc"]),
        ];
        let f = tags(
            udts(gateway(), UDTS),
            &format!(
                "[{}]",
                // A tag outside UDTs without a value source is a memory
                // tag by default; not decided here, so not reported.
                r#"{"name": "Plain", "tagType": "AtomicTag", "expression": "{[..]Speed}"}"#
            ),
            &format!("[{}]", instances.join(",")),
        );
        let d = f.lint(&["TAG008"]);
        let paths: Vec<_> = d.iter().filter_map(|d| d.node_path.as_deref()).collect();
        assert_eq!(
            paths,
            vec![
                "[default]Expr/Calc.expression",
                "[default]Nested/M/Calc.expression",
                "[default]Named/Calc.expression",
            ]
        );
    }

    #[test]
    fn not_reported() {
        let f = tags(
            gateway(),
            &folder(&[
                // Not an expression tag: the expression is not evaluated.
                r#"{"name": "Opc", "tagType": "AtomicTag", "valueSource": "opc", "expression": "{[..]Speed}"}"#.to_owned(),
                // Other expressions of a tag were not verified.
                r#"{"name": "Derived", "tagType": "AtomicTag", "valueSource": "derived", "sourceTagPath": "[.]../Speed", "deriveExpressionGetter": "{[..]Speed}"}"#.to_owned(),
                r#"{"name": "Prop", "tagType": "AtomicTag", "valueSource": "memory", "engUnit": {"bindType": "Expression", "binding": "{[..]Unit}"}}"#.to_owned(),
                // Also on an expression tag, whose own expression is fine.
                r#"{"name": "ExprProps", "tagType": "AtomicTag", "valueSource": "expr", "expression": "1", "engUnit": {"bindType": "Expression", "binding": "{[..]Unit}"}, "deriveExpressionGetter": "{[..]Speed}"}"#.to_owned(),
                // `tag()` paths and strings that merely contain `[..]`.
                expression_tag("Call", "tag('[..]Speed') + '{[..]Speed}' + {[.]..}"),
                // Other sources that contain dots.
                expression_tag("Dots", "{[...]Speed} + {[a..b]Speed} + {[.]Speed}"),
                // An invalid path is a syntax problem of its own.
                expression_tag("Bad", "{[..]Speed.Quality.X}"),
            ]),
            "[]",
        );
        assert!(f.lint(&["TAG008"]).is_empty());
    }

    #[test]
    fn unknown_tag_path_stays_silent() {
        let f = tags(
            gateway(),
            &folder(&[expression_tag("A", "{[..]Speed} + {[..]Nope}")]),
            "[]",
        );
        assert_eq!(flagged(&f.lint(&["TAG008"])).len(), 2);
        assert!(f.lint(&["TAG003"]).is_empty());
    }

    #[test]
    fn fix_is_unsafe() {
        let f = tags(
            gateway(),
            &folder(&[expression_tag(
                "A",
                "{[..]Speed} + {[..]/Speed} + {[..]Sub/Speed.Quality}",
            )]),
            "[]",
        );
        let path = tags_path(&f);
        let safe = f.run(
            &[("TAG008", "")],
            crate::engine::FixMode::DiffOnly {
                unsafe_fixes: false,
            },
        );
        assert!(!safe.fixed.iter().any(|f| f.changed()));
        let fixed = f.fixed(&[("TAG008", "")], true, &path);
        assert!(
            fixed.contains(r#""{[.]../Speed} + {[.]../Speed} + {[.]../Sub/Speed.Quality}""#),
            "{fixed}"
        );
        let mut original = std::fs::read_to_string(&path).expect("read");
        original = original
            .replace("[..]/", "[.]../")
            .replace("[..]", "[.]../");
        assert_eq!(fixed, original);
    }

    #[test]
    fn no_fix_when_the_target_is_unclear_or_escaped() {
        let f = tags(
            gateway(),
            &folder(&[
                expression_tag("A", "{[..]../Speed} + {[..]} + {[..].Quality}"),
                // Forms whose rewritten version was not verified.
                expression_tag("C", "{[..]\\Speed} + {[..]//Speed} + {[..]/\tSpeed}"),
                r#"{"name": "B", "tagType": "AtomicTag", "valueSource": "expr", "expression": "{[\u002e.]Speed}"}"#.to_owned(),
            ]),
            "[]",
        );
        let d = f.lint(&["TAG008"]);
        assert_eq!(
            flagged(&d),
            vec!["[..]", "[..]", "[..]", "[..]", "[..]", "[..]", "[\\u002e.]"]
        );
        assert!(d.iter().all(|d| d.fix.is_none()));
    }
}
