//! TAG004 unknown-history-provider.

use ignition_lint_project::index::ProjectIndex;
use ignition_lint_project::model::ModelData;
use ignition_lint_project::tags::{Tag, TagFolder, TagType};
use ignition_lint_project::{Existence, ResourceId};

use crate::checker::Checker;
use crate::diagnostic::Severity;
use crate::registry::{Category, RuleMeta};
use crate::rule::{Hook, Phase, ResourceRule, RuleImpl};

pub static META: RuleMeta = RuleMeta {
    code: "TAG004",
    name: "unknown-history-provider",
    category: Category::Tag,
    default_severity: Severity::Warning,
    default_enabled: true,
    summary: "`historyProvider` is not configured on the gateway",
    explanation: r#"## What it does

Checks the `historyProvider` of every tag with history enabled against the
historian providers and database connections (which serve as SQL
historians) of the tag's gateway: the gateway collections in the same
directory (`config/resources/`) as the tag's collection. A workspace with
several gateways checks each tag against its own gateway. Names are
compared case-insensitively. When the gateway configures no historian
provider at all, nothing is reported.

A UDT member, or a member override in a UDT instance, that sets
`historyProvider` but not `historyEnabled` takes `historyEnabled` from the
UDT definitions: the instance's definition, its parent definitions and the
definitions of the nested instances the member lies in. It is checked when
they enable history. It is not checked when they disagree, a definition is
missing or defined in more than one collection of the gateway, the value is
bound to a parameter, or the definitions form a cycle or nest deeper than
32.

## Why is this bad?

Tag history for a provider that does not exist is never stored: trends and
reports silently have no data for the tag.

Values with UDT parameter placeholders (`{Historian}`) are not checked.

## Example

```json
{"name": "Speed", "historyEnabled": true, "historyProvider": "Core Historain"}
```

Use instead:

```json
{"name": "Speed", "historyEnabled": true, "historyProvider": "Core Historian"}
```

Also reported, when the UDT definition `Motor` enables history on `Speed`
(the override takes `historyEnabled` from it):

```json
{"name": "Motor1", "tagType": "UdtInstance", "typeId": "Motor",
 "tags": [{"name": "Speed", "tagType": "AtomicTag", "historyProvider": "Core Historain"}]}
```
"#,
    ..RuleMeta::DEFAULT
};

pub static RULE: RuleImpl = RuleImpl {
    meta: &META,
    phase: Phase::Project,
    hooks: &[Hook::Resource(&UnknownHistoryProvider)],
    options: None,
};

struct UnknownHistoryProvider;

impl ResourceRule for UnknownHistoryProvider {
    fn check_resource(&self, cx: &mut Checker<'_, '_>, data: &ModelData<'_>) {
        let ModelData::Tags(folder) = data else {
            return;
        };
        let Some(index) = cx.index() else {
            return;
        };
        let Some(resource) = cx.resource().map(|r| r.id) else {
            return;
        };
        for tag in &folder.tags {
            let Some(provider) = tag.history_provider else {
                continue;
            };
            let name = provider.value();
            if name.trim().is_empty() || name.contains('{') {
                continue;
            }
            let enabled = match tag.value.get("historyEnabled") {
                Some(_) => tag.history_enabled == Some(true),
                None => inherited_history(index, resource, folder, tag) == Some(true),
            };
            if enabled && index.gateway_history_provider(resource, name) == Existence::Missing {
                cx.report_in(
                    tag.file,
                    provider.range(),
                    format!("History provider `{name}` is not configured on the gateway"),
                )
                .node_path(&tag.full_path);
            }
        }
    }
}

/// `historyEnabled` of a tag that does not set it, from the UDT
/// definitions: for a member of a definition, its definition's; for a
/// member override in an instance, the outermost instance's definition's.
/// `None` when the tag is in no instance or definition, or the
/// definitions do not decide it.
fn inherited_history(
    index: &ProjectIndex<'_>,
    resource: ResourceId,
    folder: &TagFolder<'_>,
    tag: &Tag<'_>,
) -> Option<bool> {
    let mut owner = None;
    let mut at = tag.parent;
    while let Some(id) = at {
        let t = folder.tag(id);
        match t.tag_type {
            TagType::UdtType => {
                owner = Some(t);
                break;
            }
            TagType::UdtInstance if !tag.in_definition => owner = Some(t),
            _ => {}
        }
        at = t.parent;
    }
    let owner = owner?;
    let member = tag
        .path
        .strip_prefix(owner.path.as_str())?
        .strip_prefix('/')?;
    let type_id = match owner.tag_type {
        TagType::UdtType => owner.path.as_str(),
        _ => owner.type_id?.value(),
    };
    if type_id.trim().is_empty() || type_id.contains('{') {
        return None;
    }
    index.udt_member_history_enabled(resource, folder.provider, type_id, member)
}

#[cfg(test)]
mod tests {
    use crate::rules::tag::fixtures::*;
    use crate::rules::test_support::*;

    fn historian(f: Fixture) -> Fixture {
        f.resource(
            "gw/core/com.inductiveautomation.historian/historian-provider/Core Historian",
            &[(
                "config.json",
                r#"{"profile": {"type": "CoreHistorian"}, "settings": {}}"#,
            )],
        )
    }

    const TAGS: &str = r#"[
        {"name": "A", "tagType": "AtomicTag", "historyEnabled": true, "historyProvider": "core historian"},
        {"name": "B", "tagType": "AtomicTag", "historyEnabled": true, "historyProvider": "Gone"},
        {"name": "C", "tagType": "AtomicTag", "historyEnabled": false, "historyProvider": "Gone"},
        {"name": "D", "tagType": "AtomicTag", "historyEnabled": true, "historyProvider": "{Hist}"}]"#;

    #[test]
    fn unknown_providers() {
        let d = tags(historian(gateway()), TAGS, "[]").lint(&["TAG004"]);
        assert_eq!(flagged(&d), vec!["\"Gone\""]);
    }

    #[test]
    fn no_historians_in_workspace_is_unknown() {
        assert!(tags(gateway(), TAGS, "[]").lint(&["TAG004"]).is_empty());
    }

    /// `Base` enables history on `Speed`; `Motor` inherits it; `Line` holds
    /// a `Motor` as `M`; `Quiet` turns history off on its `M/Speed`;
    /// `Bound` binds it to a parameter.
    const UDTS: &str = r#"[
        {"name": "Base", "tagType": "UdtType", "tags": [
            {"name": "Speed", "tagType": "AtomicTag", "historyEnabled": true},
            {"name": "Off", "tagType": "AtomicTag", "historyEnabled": false},
            {"name": "Unset", "tagType": "AtomicTag"}]},
        {"name": "Motor", "tagType": "UdtType", "typeId": "Base", "tags": [
            {"name": "Speed", "tagType": "AtomicTag", "historyProvider": "Gone"}]},
        {"name": "Line", "tagType": "UdtType", "tags": [
            {"name": "M", "tagType": "UdtInstance", "typeId": "Motor"}]},
        {"name": "Quiet", "tagType": "UdtType", "tags": [
            {"name": "M", "tagType": "UdtInstance", "typeId": "Motor", "tags": [
                {"name": "Speed", "tagType": "AtomicTag", "historyEnabled": false}]}]},
        {"name": "Bound", "tagType": "UdtType", "parameters": {"H": true}, "tags": [
            {"name": "Speed", "tagType": "AtomicTag",
             "historyEnabled": {"bindType": "parameter", "binding": "{H}"}}]}]"#;

    fn member(instance: &str, type_id: &str, path: &[&str], provider: &str) -> String {
        let mut tag = format!(
            r#"{{"name": "{}", "tagType": "AtomicTag", "historyProvider": "{provider}"}}"#,
            path[path.len() - 1]
        );
        for name in path[..path.len() - 1].iter().rev() {
            tag = format!(r#"{{"name": "{name}", "tagType": "UdtInstance", "tags": [{tag}]}}"#);
        }
        format!(
            r#"{{"name": "{instance}", "tagType": "UdtInstance", "typeId": "{type_id}", "tags": [{tag}]}}"#
        )
    }

    #[test]
    fn overrides_take_history_enabled_from_the_definitions() {
        let instances = [
            member("FromParent", "Motor", &["Speed"], "Gone"),
            member("Known", "Motor", &["Speed"], "Core Historian"),
            member("Off", "Motor", &["Off"], "Gone"),
            member("Unset", "Motor", &["Unset"], "Gone"),
            member("Nested", "Line", &["M", "Speed"], "Gone"),
            member("Disagree", "Quiet", &["M", "Speed"], "Gone"),
            member("Bound", "Bound", &["Speed"], "Gone"),
            member("NoType", "Missing", &["Speed"], "Gone"),
            member("Named", "[default]_types_/Motor", &["Speed"], "Gone"),
        ];
        let f = tags(
            udts(historian(gateway()), UDTS),
            "[]",
            &format!("[{}]", instances.join(",")),
        );
        let d = f.lint(&["TAG004"]);
        let paths: Vec<_> = d.iter().filter_map(|d| d.node_path.as_deref()).collect();
        // The member of `Motor` that sets only `historyProvider` inherits
        // `historyEnabled` from `Base`.
        assert_eq!(
            paths,
            vec![
                "[default]FromParent/Speed",
                "[default]Nested/M/Speed",
                "[default]Named/Speed",
                "[default]_types_/Motor/Speed",
            ]
        );
    }

    #[test]
    fn an_explicit_value_on_the_override_wins() {
        let instances = r#"[
            {"name": "A", "tagType": "UdtInstance", "typeId": "Motor", "tags": [
                {"name": "Speed", "tagType": "AtomicTag", "historyEnabled": false,
                 "historyProvider": "Gone"}]},
            {"name": "B", "tagType": "UdtInstance", "typeId": "Base", "tags": [
                {"name": "Off", "tagType": "AtomicTag", "historyEnabled": true,
                 "historyProvider": "Gone"}]}]"#;
        let d = tags(udts(historian(gateway()), UDTS), "[]", instances).lint(&["TAG004"]);
        let paths: Vec<_> = d.iter().filter_map(|d| d.node_path.as_deref()).collect();
        assert_eq!(
            paths,
            vec!["[default]B/Off", "[default]_types_/Motor/Speed"]
        );
    }

    #[test]
    fn definitions_in_folders_nested_overrides_and_any_case() {
        let udts_json = r#"[
            {"name": "Base", "tagType": "UdtType", "tags": [
                {"name": "F", "tagType": "Folder", "tags": [
                    {"name": "Speed", "tagType": "AtomicTag", "historyEnabled": true}]}]},
            {"name": "Fold", "tagType": "Folder", "tags": [
                {"name": "InFolder", "tagType": "UdtType", "typeId": "BASE", "tags": []}]},
            {"name": "Line", "tagType": "UdtType", "tags": [
                {"name": "M", "tagType": "UdtInstance", "typeId": "Fold/InFolder", "tags": [
                    {"name": "F", "tagType": "Folder", "tags": [
                        {"name": "Speed", "tagType": "AtomicTag", "historyProvider": "Gone"}]}]}]}]"#;
        let instances = format!(
            "[{}]",
            [
                member("A", "fold/infolder", &["f", "SPEED"], "Gone"),
                r#"{"name": "B", "tagType": "UdtInstance", "typeId": "Base", "tags": [
                    {"name": "F", "tagType": "Folder", "tags": [
                        {"name": "Speed", "tagType": "AtomicTag", "historyProvider": "Gone"}]}]}"#
                    .to_owned(),
            ]
            .join(",")
        );
        let d = tags(udts(historian(gateway()), udts_json), "[]", &instances).lint(&["TAG004"]);
        let paths: Vec<_> = d.iter().filter_map(|d| d.node_path.as_deref()).collect();
        assert_eq!(
            paths,
            vec![
                "[default]A/f/SPEED",
                "[default]B/F/Speed",
                "[default]_types_/Line/M/F/Speed",
            ]
        );
    }

    #[test]
    fn cycles_are_unknown() {
        let udts_json = r#"[
            {"name": "A", "tagType": "UdtType", "typeId": "B", "tags": []},
            {"name": "B", "tagType": "UdtType", "typeId": "A", "tags": [
                {"name": "Speed", "tagType": "AtomicTag", "historyEnabled": true}]}]"#;
        let instances = format!("[{}]", member("I", "A", &["Speed"], "Gone"));
        let f = tags(udts(historian(gateway()), udts_json), "[]", &instances);
        assert!(f.lint(&["TAG004"]).is_empty());
    }

    /// Each definition `Dk` inherits from `D(k+1)` and holds one as `a`:
    /// the walk reaches the definitions by exponentially many routes and
    /// must read each once.
    #[test]
    fn many_routes_to_one_definition_are_read_once() {
        // 32: reading a definition once per route takes minutes.
        let n = 32;
        let mut defs: Vec<String> = (0..n)
            .map(|k| {
                format!(
                    r#"{{"name": "D{k}", "tagType": "UdtType", "typeId": "D{next}", "tags": [
                        {{"name": "a", "tagType": "UdtInstance", "typeId": "D{next}"}}]}}"#,
                    next = k + 1
                )
            })
            .collect();
        defs.push(format!(
            r#"{{"name": "D{n}", "tagType": "UdtType", "tags": [
                {{"name": "x", "tagType": "AtomicTag", "historyEnabled": true}}]}}"#
        ));
        let mut path = vec!["a"; 8];
        path.push("x");
        let instances = format!("[{}]", member("I", "D0", &path, "Gone"));
        let f = tags(
            udts(historian(gateway()), &format!("[{}]", defs.join(","))),
            "[]",
            &instances,
        );
        let started = std::time::Instant::now();
        let d = f.lint(&["TAG004"]);
        assert_eq!(flagged(&d), vec!["\"Gone\""]);
        assert!(started.elapsed().as_secs() < 5, "{:?}", started.elapsed());
    }

    /// A second collection `dev` of the default gateway, inheriting from
    /// `core`.
    fn dev(f: Fixture) -> Fixture {
        f.file(
            "gw/dev/config-mode.json",
            r#"{"title": "dev", "parent": "core"}"#,
        )
    }

    #[test]
    fn every_collection_of_the_gateway_counts() {
        let f = tags(dev(gateway()), TAGS, "[]");
        let f = f.resource(
            "gw/dev/com.inductiveautomation.historian/historian-provider/Core Historian",
            &[("config.json", r#"{"profile": {}, "settings": {}}"#)],
        );
        assert_eq!(flagged(&f.lint(&["TAG004"])), vec!["\"Gone\""]);
    }

    #[test]
    fn a_definition_in_two_collections_is_unknown() {
        let f = udts(historian(dev(gateway())), UDTS);
        let f = f
            .file(
                "gw/dev/ignition/tag-type-definition/default/unary-resource.json",
                r#"{"scope": "G", "version": 1, "restricted": false, "overridable": true,
                    "files": ["udts.json"], "attributes": {"config": {}}}"#,
            )
            .file(
                "gw/dev/ignition/tag-type-definition/default/udts.json",
                r#"[{"name": "Motor", "tagType": "UdtType", "typeId": "Base", "tags": []}]"#,
            );
        let instances = format!("[{}]", member("I", "Motor", &["Speed"], "Gone"));
        // `Motor` depends on the gateway's deployment mode: neither the
        // instance nor `Motor`'s own member is decided (with `Motor` in
        // `core` only, both are reported).
        assert!(tags(f, "[]", &instances).lint(&["TAG004"]).is_empty());
    }

    /// A gateway (collection `core` in `dir`, inheriting from `system`,
    /// which Ignition does not write to disk) with tag provider `default`
    /// and a tag `T` historised on `provider`.
    fn gateway_at(f: Fixture, dir: &str, provider: &str) -> Fixture {
        let tags = format!(
            r#"[{{"name": "T", "tagType": "AtomicTag", "historyEnabled": true, "historyProvider": "{provider}"}}]"#
        );
        f.file(
            &format!("{dir}/core/config-mode.json"),
            r#"{"title": "core", "parent": "system"}"#,
        )
        .resource(
            &format!("{dir}/core/ignition/tag-provider/default"),
            &[(
                "config.json",
                r#"{"profile": {"type": "STANDARD"}, "settings": {}}"#,
            )],
        )
        .resource(
            &format!("{dir}/core/ignition/tag-definition/default"),
            &[("tags.json", tags.as_str())],
        )
    }

    fn with(f: Fixture, dir: &str, module: &str, kind: &str, name: &str) -> Fixture {
        f.resource(
            &format!("{dir}/core/{module}/{kind}/{name}"),
            &[("config.json", r#"{"profile": {}, "settings": {}}"#)],
        )
    }

    #[test]
    fn each_gateway_has_its_own_providers() {
        const HIST: &str = "com.inductiveautomation.historian";
        let f = gateway_at(Fixture::new(), "ot", "It Only");
        let f = with(f, "ot", HIST, "historian-provider", "Ot Historian");
        let f = gateway_at(f, "it", "It Db");
        let f = with(f, "it", HIST, "historian-provider", "It Only");
        let f = with(f, "it", "ignition", "database-connection", "It Db");
        let d = f.lint(&["TAG004"]);
        assert_eq!(flagged(&d), vec!["\"It Only\""]);
        let file = d[0].file.path().to_string_lossy().replace('\\', "/");
        assert!(file.contains("/ot/core/"), "{file}");

        // A database connection of another gateway is no SQL historian here.
        let f = gateway_at(Fixture::new(), "ot", "It Db");
        let f = with(f, "ot", HIST, "historian-provider", "Ot Historian");
        let f = gateway_at(f, "it", "It Db");
        let f = with(f, "it", "ignition", "database-connection", "It Db");
        assert_eq!(flagged(&f.lint(&["TAG004"])), vec!["\"It Db\""]);
    }

    #[test]
    fn a_gateway_without_historians_is_unknown() {
        let f = gateway_at(Fixture::new(), "ot", "Anything");
        let f = gateway_at(f, "it", "It Only");
        let f = with(
            f,
            "it",
            "com.inductiveautomation.historian",
            "historian-provider",
            "It Only",
        );
        assert!(f.lint(&["TAG004"]).is_empty());
    }
}
