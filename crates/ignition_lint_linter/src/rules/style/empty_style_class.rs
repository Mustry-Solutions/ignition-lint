//! STYLE003 empty-style-class.

use ignition_lint_json::{Value, ValueKind};
use ignition_lint_project::model::ModelData;
use ignition_lint_project::perspective::StyleClass;

use super::css_mentions;
use super::unsupported_style_property::is_style_property;
use crate::checker::Checker;
use crate::diagnostic::Severity;
use crate::registry::{Category, RuleMeta};
use crate::rule::{Hook, Phase, ResourceRule, RuleImpl};

pub static META: RuleMeta = RuleMeta {
    code: "STYLE003",
    name: "empty-style-class",
    category: Category::Style,
    default_severity: Severity::Info,
    default_enabled: true,
    summary: "Style class defines no styles",
    explanation: r#"## What it does

Reports style classes whose base style and every variant (pseudo-class
and media-query variants) define no style properties and no animation.
A class whose only properties are ones Perspective leaves out of the
compiled class (see `unsupported-style-property`) is empty too.
Classes that the project stylesheet or a gateway theme uses in a selector
(`.psc-<name>`) are marker classes and are not reported.

## Why is this bad?

An empty style class does nothing: components that use it look exactly
the same without it. It is usually a class whose styles were moved
elsewhere, or a placeholder that was never filled in.

## Example

```json
{"base": {"style": {}}, "variants": []}
```

Give the class styles, or delete it and remove it from the components
that use it.
"#,
    ..RuleMeta::DEFAULT
};

pub static RULE: RuleImpl = RuleImpl {
    meta: &META,
    phase: Phase::Project,
    hooks: &[Hook::Resource(&EmptyStyleClass)],
    options: None,
};

struct EmptyStyleClass;

impl ResourceRule for EmptyStyleClass {
    fn check_resource(&self, cx: &mut Checker<'_, '_>, data: &ModelData<'_>) {
        let ModelData::StyleClass(s) = data else {
            return;
        };
        if !s.problems.is_empty() || !compiles_to_nothing(s) {
            return;
        }
        let Some(resource) = cx.resource() else {
            return;
        };
        if let Some((index, project)) = cx.project_index()
            && css_mentions(index, project, &format!("psc-{}", resource.path))
        {
            return;
        }
        let range = s.base_style.or(s.base).map_or(s.root.range, |v| v.range);
        let message = if s.is_empty() {
            format!("Style class `{}` defines no styles", resource.path)
        } else {
            format!(
                "Style class `{}` defines no styles Perspective compiles, only properties it leaves out",
                resource.path
            )
        };
        cx.report_in(s.file, range, message)
            .node_path(resource.path.to_string());
    }
}

/// True when the class has no animation and none of its styles holds a
/// property Perspective compiles.
fn compiles_to_nothing(s: &StyleClass<'_>) -> bool {
    if s.is_empty() {
        return true;
    }
    let animated = s.animation.is_some_and(has_content)
        || s.variants
            .iter()
            .any(|v| v.animation.is_some_and(has_content));
    !animated
        && s.base_style
            .into_iter()
            .chain(s.variants.iter().filter_map(|v| v.style))
            .all(|style| match &style.kind {
                ValueKind::Object(o) => !o.keys().any(is_style_property),
                ValueKind::Null => true,
                // Not a style object: leave the verdict to `is_empty`.
                _ => false,
            })
}

fn has_content(v: &Value<'_>) -> bool {
    match &v.kind {
        ValueKind::Object(o) => !o.is_empty(),
        ValueKind::Array(a) => !a.is_empty(),
        ValueKind::Null => false,
        _ => true,
    }
}

#[cfg(test)]
mod tests {
    use crate::rules::test_support::*;

    fn class(f: Fixture, name: &str, json: &str) -> Fixture {
        f.resource(
            &format!("projects/p/com.inductiveautomation.perspective/style-classes/{name}"),
            &[("style.json", json)],
        )
    }

    #[test]
    fn empty_and_non_empty_classes() {
        let f = class(
            Fixture::new(),
            "Empty",
            r#"{"base": {"style": {}}, "variants": []}"#,
        );
        let f = class(f, "Full", r#"{"base": {"style": {"color": "red"}}}"#);
        let f = class(
            f,
            "Hover",
            r#"{"base": {"style": {}}, "variants": [{"pseudo": "hover", "style": {"color": "red"}}]}"#,
        );
        let d = f.lint(&["STYLE003"]);
        assert_eq!(
            messages(&d).into_iter().map(|m| m.1).collect::<Vec<_>>(),
            vec!["Style class `Empty` defines no styles".to_owned()]
        );
    }

    #[test]
    fn classes_with_only_unsupported_properties_are_empty() {
        let f = class(
            Fixture::new(),
            "Sized",
            r#"{"base": {"style": {"width": "5px"}}, "variants": [{"pseudo": "hover", "style": {"display": "flex"}}]}"#,
        );
        let f = class(
            f,
            "Mixed",
            r#"{"base": {"style": {"width": "5px", "color": "red"}}}"#,
        );
        let f = class(
            f,
            "Animated",
            r#"{"base": {"style": {"width": "5px"}, "animation": {"duration": "2s"}}}"#,
        );
        let d = f.lint(&["STYLE003"]);
        assert_eq!(
            messages(&d).into_iter().map(|m| m.1).collect::<Vec<_>>(),
            vec![
                "Style class `Sized` defines no styles Perspective compiles, only properties it leaves out"
                    .to_owned()
            ]
        );
    }

    #[test]
    fn marker_classes_used_by_the_stylesheet_are_fine() {
        let f = class(Fixture::new(), "Marker", r#"{"base": {"style": {}}}"#).resource(
            "projects/p/com.inductiveautomation.perspective/stylesheet",
            &[("stylesheet.css", ".psc-Marker .x { color: red }")],
        );
        assert!(f.lint(&["STYLE003"]).is_empty());
    }
}
