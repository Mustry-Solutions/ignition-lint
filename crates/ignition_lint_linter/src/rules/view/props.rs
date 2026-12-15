//! Shared component and custom property checks.

use crate::checker::Checker;
use crate::diagnostic::Severity;
use ignition_lint_json::Value;
use ignition_lint_project::Owner;
use ignition_lint_project::view::{Component, PropertyDef, View};
use ignition_lint_stubs::{Additional, ComponentType};
use ignition_lint_text::TextRange;

pub(super) enum SchemaKeys {
    Props,
    Position,
}

/// Both the JSON object and its propConfig can supply a key. Only report
/// missing keys on closed schemas, and only once for a bound property.
pub(super) fn check_schema_keys(
    cx: &mut Checker<'_, '_>,
    view: &View<'_>,
    component: &Component<'_>,
    ct: &ComponentType,
    kind: SchemaKeys,
) {
    let (category, object) = match kind {
        SchemaKeys::Props => ("props", component.props),
        SchemaKeys::Position => ("position", component.position),
    };
    let closed = |ty: &ComponentType| match kind {
        SchemaKeys::Props => ty.props_closed(),
        SchemaKeys::Position => ty
            .child_position
            .is_some_and(|s| matches!(s.additional_properties, Additional::Forbidden)),
    };
    if !closed(ct) {
        return;
    }
    let history = cx.ignition_version().component_history(ct.id);
    let mut seen = Vec::new();
    let mut check = |key: &str, range| {
        let declared = |ty: &ComponentType| match kind {
            SchemaKeys::Props => ty.prop(key).is_some(),
            SchemaKeys::Position => ty.child_position_prop(key).is_some(),
        };
        let difference = crate::rules::helpers::patch_difference(history, |other| {
            let other = other?;
            closed(other).then(|| declared(other))
        });
        let path = || format!("{}.{category}.{key}", component.path);
        let id = ct.id;
        if let Some((yes, no)) = difference {
            let warning = cx.severity().min(Severity::Warning);
            cx.report(
                range,
                format!(
                    "`{category}.{key}` on `{id}` is declared in Ignition {yes} but missing in {no}"
                ),
            )
            .node_path(path())
            .severity(warning);
        } else if !declared(ct) {
            let message = match kind {
                SchemaKeys::Props => format!("`{key}` is not a property of `{id}`"),
                SchemaKeys::Position => {
                    format!("`position.{key}` has no effect in a `{id}` parent")
                }
            };
            cx.report(range, message).node_path(path());
        } else {
            return false;
        }
        true
    };
    if let Some(object) = object.and_then(|p| p.as_object()) {
        for member in &object.members {
            if check(member.key(), member.key.range()) {
                seen.push(member.key());
            }
        }
    }
    for config in view.prop_configs_of(Owner::Component(component.id)) {
        let name = config.path.name;
        if config.path.category == category
            && !name.is_empty()
            && !seen.contains(&name)
            && check(name, config.key.range())
        {
            seen.push(name);
        }
    }
}

/// The ign-lint path of an owner: `""` for the view, else the component's
/// ign-lint path (`root.root.children[0].Button`).
pub fn owner_ign<'v>(view: &'v View<'_>, owner: Owner) -> &'v str {
    match owner {
        Owner::Component(id) => &view.component(id).ign_lint_path,
        _ => "",
    }
}

/// `owner.key` in ign-lint's notation (`custom.x` for the view).
pub fn ign_full_path(view: &View<'_>, owner: Owner, key: &str) -> String {
    let base = owner_ign(view, owner);
    if base.is_empty() {
        key.to_owned()
    } else {
        format!("{base}.{key}")
    }
}

/// The JSON object of an owner: the component, or the view document.
pub fn owner_object<'a>(view: &View<'a>, owner: Owner) -> Option<&'a Value<'a>> {
    match owner {
        Owner::Component(id) => Some(view.component(id).value),
        Owner::View => Some(view.root),
        _ => None,
    }
}

/// The `propConfig` object of an owner.
pub fn owner_prop_config<'a>(view: &View<'a>, owner: Owner) -> Option<&'a Value<'a>> {
    match owner {
        Owner::Component(id) => view.component(id).prop_config,
        Owner::View => view.prop_config,
        _ => None,
    }
}

/// The range to report for a property definition: its key in
/// `custom`/`params`, else the key of its first `propConfig` entry.
pub fn def_range(view: &View<'_>, def: &PropertyDef<'_>) -> TextRange {
    if let Some(key) = def.key {
        return key.range();
    }
    let prefix = def.category.name();
    view.prop_configs_of(def.owner)
        .find(|c| c.path.category == prefix && c.path.name == def.name)
        .map_or_else(|| def.range(), |c| c.key.range())
}

/// Follows a property path (`custom.a.b[0]`) from `object`.
pub fn lookup<'a>(object: &'a Value<'a>, path: &str) -> Option<&'a Value<'a>> {
    let mut at = object;
    for segment in path.split('.') {
        let (name, mut rest) = match segment.find('[') {
            Some(i) => segment.split_at(i),
            None => (segment, ""),
        };
        if !name.is_empty() {
            at = at.get(name)?;
        }
        while let Some(stripped) = rest.strip_prefix('[') {
            let (index, tail) = stripped.split_once(']')?;
            at = at.index(index.parse().ok()?)?;
            rest = tail;
        }
    }
    Some(at)
}

/// Whether `pattern` (with `*` and `?` wildcards; everything else, `[`
/// included, literal) matches all of `text`, like ign-lint's exemptions.
pub fn wildcard_match(pattern: &str, text: &str) -> bool {
    let (p, t): (Vec<char>, Vec<char>) = (pattern.chars().collect(), text.chars().collect());
    let (mut pi, mut ti) = (0, 0);
    let (mut star, mut star_t) = (None, 0);
    while ti < t.len() {
        if pi < p.len() && (p[pi] == '?' || p[pi] == t[ti]) {
            pi += 1;
            ti += 1;
        } else if pi < p.len() && p[pi] == '*' {
            star = Some(pi);
            star_t = ti;
            pi += 1;
        } else if let Some(s) = star {
            pi = s + 1;
            star_t += 1;
            ti = star_t;
        } else {
            return false;
        }
    }
    p[pi..].iter().all(|c| *c == '*')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wildcards() {
        assert!(wildcard_match(
            "root.root.children[?].*",
            "root.root.children[0].A.custom.x"
        ));
        assert!(!wildcard_match(
            "root.root.children[?].*",
            "root.root.children[10].A.custom.x"
        ));
        assert!(wildcard_match("data", "data"));
        assert!(!wildcard_match("data", "data2"));
        assert!(wildcard_match("d*", "data2"));
    }

    #[test]
    fn lookups() {
        let v = ignition_lint_json::parse(r#"{"custom": {"a": {"b": [1, {"c": 2}]}}}"#).unwrap();
        assert_eq!(
            lookup(&v, "custom.a.b[1].c").and_then(Value::as_i64),
            Some(2)
        );
        assert!(lookup(&v, "custom.x").is_none());
    }
}
