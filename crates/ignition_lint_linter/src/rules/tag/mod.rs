//! TAG: tags and gateway resources.

pub mod alarm_bind_type;
pub mod invalid_cron;
pub mod parent_folder_as_provider;
pub mod tag_change_paths;
pub mod undefined_udt_parameter;
pub mod unknown_history_provider;
pub mod unknown_tag_path;
pub mod unknown_udt_type;

pub(crate) use ignition_lint_project::tags::definition_path;

use ignition_lint_project::tags::{Tag, TagFolder, TagType};

/// For a tag that is a UDT member and takes properties it does not set from
/// the UDT definitions: the definition (`typeId`) and the member's path in
/// it. For a member of a definition, its definition; for a member override
/// in an instance, the outermost instance's definition. `None` when the tag
/// is in no instance or definition, or the type id is empty or has a
/// placeholder.
pub(crate) fn udt_member<'t>(
    folder: &'t TagFolder<'t>,
    tag: &'t Tag<'t>,
) -> Option<(&'t str, &'t str)> {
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
    Some((type_id, member))
}

#[cfg(test)]
pub(crate) mod fixtures {
    use crate::rules::test_support::Fixture;

    /// A gateway collection `core` with tag provider `default`.
    pub fn gateway() -> Fixture {
        Fixture::new()
            .file("gw/core/config-mode.json", r#"{"title": "core"}"#)
            .resource(
                "gw/core/ignition/tag-provider/default",
                &[(
                    "config.json",
                    r#"{"profile": {"type": "STANDARD"}, "settings": {}}"#,
                )],
            )
    }

    fn unary(file: &str) -> String {
        format!(
            r#"{{"scope": "G", "version": 1, "restricted": false, "overridable": true,
                "files": [{file}], "attributes": {{"config": {{}}}}}}"#
        )
    }

    /// Adds UDT definitions (`udts.json` of the provider's `_types_` root).
    pub fn udts(f: Fixture, udts: &str) -> Fixture {
        let dir = "gw/core/ignition/tag-type-definition/default";
        f.file(
            &format!("{dir}/unary-resource.json"),
            &unary("\"udts.json\""),
        )
        .file(&format!("{dir}/udts.json"), udts)
    }

    /// Adds tags (`tags.json`) and UDT instances (`udts.json`) at the
    /// provider root.
    pub fn tags(f: Fixture, tags: &str, instances: &str) -> Fixture {
        let dir = "gw/core/ignition/tag-definition/default";
        f.file(
            &format!("{dir}/unary-resource.json"),
            &unary("\"tags.json\", \"udts.json\""),
        )
        .file(&format!("{dir}/tags.json"), tags)
        .file(&format!("{dir}/udts.json"), instances)
    }
}

#[cfg(test)]
mod tests {
    #[test]
    fn definition_paths() {
        assert_eq!(
            super::definition_path("Motors/Motor"),
            (None, "Motors/Motor")
        );
        assert_eq!(
            super::definition_path("[default]_types_/Motors/Motor"),
            (Some("default"), "Motors/Motor")
        );
        assert_eq!(super::definition_path("_types_/A"), (None, "A"));
    }
}
