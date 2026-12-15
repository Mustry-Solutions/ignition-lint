//! Exact targets share the 8.3.3 tables. A family indexes only the names
//! whose contracts differ, once per process, independently of the workspace.
use crate::{ComponentType, Function, Member, system_member, system_members};
use std::collections::BTreeMap;
use std::sync::OnceLock;

#[rustfmt::skip]
#[path = "generated_2027.rs"]
mod v2027;
#[rustfmt::skip]
#[path = "generated_81.rs"]
mod v81;
#[rustfmt::skip]
#[path = "generated_8151.rs"]
mod v8151;
#[rustfmt::skip]
#[path = "generated_8310.rs"]
mod v8310;
#[rustfmt::skip]
#[path = "generated_8311.rs"]
mod v8311;
#[rustfmt::skip]
#[path = "generated_834.rs"]
mod v834;
#[rustfmt::skip]
#[path = "generated_836.rs"]
mod v836;
#[rustfmt::skip]
#[path = "generated_837.rs"]
mod v837;
#[rustfmt::skip]
#[path = "generated_838.rs"]
mod v838;
#[rustfmt::skip]
#[path = "generated_839.rs"]
mod v839;

mod base {
    pub(super) const MEMBERS: &[(&str, Option<crate::Member>)] = &[];
    pub(super) const COMPONENT_TYPES: &[crate::ComponentType] = &[];
    pub(super) const REMOVED: &[&str] = &[];
}

type Changes = &'static [(&'static str, Option<Member>)];
type Components = (&'static [ComponentType], &'static [&'static str]);
type History<T> = Vec<(IgnitionVersion, Option<T>)>;

#[derive(Default)]
struct Family {
    members: BTreeMap<&'static str, History<Member>>,
    components: BTreeMap<&'static str, History<&'static ComponentType>>,
}

impl Family {
    fn new(releases: &[IgnitionVersion]) -> Self {
        let mut index = Self::default();
        for release in releases {
            let (members, (components, removed)) = release.tables();
            for &(path, _) in members {
                index.members.entry(path).or_default();
            }
            for id in components
                .iter()
                .map(|c| c.id)
                .chain(removed.iter().copied())
            {
                index.components.entry(id).or_default();
            }
        }
        for (&path, history) in &mut index.members {
            history.extend(releases.iter().map(|&v| (v, v.exact_member(path))));
        }
        for (&id, history) in &mut index.components {
            history.extend(releases.iter().map(|&v| (v, v.exact_component(id))));
        }
        index
    }
}

// List measured releases in chronological order within each family.
macro_rules! targets {
    ($($(#[$attr:meta])* $family:ident $line:literal => [$($patch:ident $name:literal $data:ident),+ $(,)?]),+ $(,)?) => {
        #[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
        pub enum IgnitionVersion { $($(#[$attr])* $family, $($patch,)+)+ }

        impl IgnitionVersion {
            pub const EXACT: &'static [Self] = &[$($(Self::$patch,)+)+];
            pub const FAMILIES: &'static [Self] = &[$(Self::$family),+];

            pub fn family(self) -> Self {
                match self { $(Self::$family $(| Self::$patch)+ => Self::$family,)+ }
            }

            pub fn releases(self) -> &'static [Self] {
                match self { $(Self::$family $(| Self::$patch)+ => &[$(Self::$patch),+],)+ }
            }

            fn index(self) -> Option<&'static Family> {
                match self {
                    $(Self::$family if self.releases().len() > 1 => {
                        static INDEX: OnceLock<Family> = OnceLock::new();
                        Some(INDEX.get_or_init(|| Family::new(self.releases())))
                    },)+
                    _ => None,
                }
            }

            fn tables(self) -> (Changes, Components) {
                match self {
                    $($(Self::$patch => ($data::MEMBERS, ($data::COMPONENT_TYPES, $data::REMOVED)),)+)+
                    _ => self.releases().last().unwrap().tables(),
                }
            }

            fn name(self) -> &'static str {
                match self { $(Self::$family => $line, $(Self::$patch => $name,)+)+ }
            }
        }
    };
}

targets! {
    V81 "8.1" => [
        V8148 "8.1.48" v81,
        V8151 "8.1.51" v8151,
    ],
    #[default]
    V83 "8.3" => [
        V833 "8.3.3" base,
        V834 "8.3.4" v834,
        V836 "8.3.6" v836,
        V837 "8.3.7" v837,
        V838 "8.3.8" v838,
        V839 "8.3.9" v839,
        V8310 "8.3.10" v8310,
        V8311 "8.3.11" v8311,
    ],
    V2027 "2027" => [V2027Beta3 "2027.2.0-beta3" v2027],
}

impl std::str::FromStr for IgnitionVersion {
    type Err = String;

    fn from_str(line: &str) -> Result<Self, Self::Err> {
        Self::FAMILIES.iter().chain(Self::EXACT).copied()
            .find(|version| version.name() == line)
            .ok_or_else(|| format!(
                "unknown Ignition version `{line}`, expected 8.1, 8.3 or 2027, or a measured release ({})",
                Self::EXACT.iter().map(|v| v.name()).collect::<Vec<_>>().join(", ")
            ))
    }
}

impl std::fmt::Display for IgnitionVersion {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(self.name())
    }
}

impl IgnitionVersion {
    /// Only automatic gateway detection may fall back to a family.
    pub fn from_gateway(build: &str) -> Option<Self> {
        let version = build.split_whitespace().next()?;
        version.parse().ok().or_else(|| {
            Self::FAMILIES.iter().copied().find(|line| {
                version
                    .strip_prefix(line.name())
                    .is_some_and(|s| s.starts_with('.'))
            })
        })
    }

    fn exact_member(self, path: &str) -> Option<Member> {
        let changes = self.tables().0;
        match changes.binary_search_by(|(p, _)| p.cmp(&path)) {
            Ok(i) => changes[i].1,
            Err(_) => system_member(path),
        }
    }

    /// Empty for a pin or an API inherited unchanged across the family.
    pub fn member_history(self, path: &str) -> &'static [(Self, Option<Member>)] {
        self.index()
            .and_then(|i| i.members.get(path))
            .map_or(&[], Vec::as_slice)
    }

    pub fn component_history(self, id: &str) -> &'static [(Self, Option<&'static ComponentType>)] {
        self.index()
            .and_then(|i| i.components.get(id))
            .map_or(&[], Vec::as_slice)
    }

    pub fn known_on_another_line(self, path: &str) -> bool {
        Self::FAMILIES
            .iter()
            .any(|&v| v != self && v.system_member(path).is_some())
    }

    pub fn system_member(self, path: &str) -> Option<Member> {
        if let Some(index) = self.index() {
            return match index.members.get(path) {
                Some(history) => history.iter().rev().find_map(|(_, m)| *m),
                None => system_member(path),
            };
        }
        self.exact_member(path)
    }

    pub fn system_function(self, path: &str) -> Option<&'static Function> {
        match self.system_member(path)? {
            Member::Function(f) => Some(f),
            _ => None,
        }
    }

    /// Direct children used on the spelling suggestion path only.
    pub fn system_members(self, package: &str) -> impl Iterator<Item = Member> {
        let mut names = std::collections::BTreeSet::new();
        let patches = if self.index().is_some() {
            self.releases()
        } else {
            std::slice::from_ref(&self)
        };
        for patch in patches {
            for &(path, _) in patch.tables().0 {
                if path
                    .rsplit_once('.')
                    .is_some_and(|(parent, _)| parent == package)
                {
                    names.insert(path);
                }
            }
        }
        system_members(package)
            .map(|m| m.path())
            .chain(names.into_iter().filter(|p| system_member(p).is_none()))
            .filter_map(move |path| self.system_member(path))
    }

    fn exact_component(self, id: &str) -> Option<&'static ComponentType> {
        let (types, removed) = self.tables().1;
        if removed.binary_search(&id).is_ok() {
            return None;
        }
        types
            .binary_search_by(|c| c.id.cmp(id))
            .ok()
            .map(|i| &types[i])
            .or_else(|| crate::component_type(id))
    }

    pub fn component_type(self, id: &str) -> Option<&'static ComponentType> {
        if let Some(index) = self.index() {
            return match index.components.get(id) {
                Some(history) => history.iter().rev().find_map(|(_, c)| *c),
                None => crate::component_type(id),
            };
        }
        self.exact_component(id)
    }
}

pub(super) fn additional_shared_schema(name: &str) -> Option<&'static crate::Schema> {
    v2027::SHARED_SCHEMAS
        .binary_search_by_key(&name, |(key, _)| *key)
        .ok()
        .map(|i| v2027::SHARED_SCHEMAS[i].1)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn overrides_are_sorted_and_visible_in_their_packages() {
        for &version in IgnitionVersion::EXACT {
            assert_eq!(version.to_string().parse(), Ok(version));
            let (changes, (types, removed)) = version.tables();
            assert!(changes.windows(2).all(|pair| pair[0].0 < pair[1].0));
            assert!(types.windows(2).all(|pair| pair[0].id < pair[1].id));
            assert!(removed.windows(2).all(|pair| pair[0] < pair[1]));
            for &(path, entry) in changes {
                let parent = path.rsplit_once('.').unwrap().0;
                let count = version
                    .system_members(parent)
                    .filter(|m| m.path() == path)
                    .count();
                assert_eq!(count, usize::from(entry.is_some()), "{version} {path}");
                assert_eq!(
                    version.system_member(path).map(|m| m.path()),
                    entry.map(|_| path)
                );
            }
        }
    }
}
