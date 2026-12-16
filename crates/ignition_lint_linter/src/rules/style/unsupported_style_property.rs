//! STYLE004 unsupported-style-property.

use ignition_lint_json::Value;
use ignition_lint_project::FileId;
use ignition_lint_project::model::ModelData;

use crate::checker::Checker;
use crate::diagnostic::Severity;
use crate::registry::{Category, RuleMeta};
use crate::rule::{Hook, Phase, ResourceRule, RuleImpl};

pub static META: RuleMeta = RuleMeta {
    code: "STYLE004",
    name: "unsupported-style-property",
    category: Category::Style,
    default_severity: Severity::Warning,
    default_enabled: true,
    summary: "Style class property that Perspective leaves out of the compiled class",
    explanation: r##"## What it does

Reports each key of a style class `style` object (the base style and
the style of every variant, pseudo-class and media-query variants alike)
that is not one of the 68 properties Perspective compiles into the class's
CSS. Keys are matched exactly and case-sensitively, as Perspective does:
`background-color` and `BackgroundColor` are not `backgroundColor`.
The animation settings of a class are not style properties and are not
checked.

Only style classes are checked. A component's own `props.style` is
applied by the browser as written, so any CSS property works there.

## Why is this bad?

Perspective writes a style class to CSS with a fixed list of properties
(color, background parts, border parts, fonts, margins, padding,
outline parts, overflow, text, `cursor`, `opacity`, `boxShadow`,
`fill`, `stroke`, `strokeWidth`). Any other key (`width`, `display`,
`flex`, `position`, `zIndex`, `transition`, the `border` and
`background` shorthands, custom properties such as `--accent`, ...)
compiles to nothing, without a warning; verified on Ignition 8.3.3 and
8.3.11. The key stays in `style.json`, so the class looks configured
while components that use it never get the property.

## Example

```json
{"base": {"style": {"color": "#1B5E20", "width": "120px"}}}
```

`width` never reaches the page. Set it on the component's
`props.style`, or in the project's `stylesheet.css` (here for a class
`Brand/Primary`):

```css
.psc-Brand\/Primary { width: 120px; }
```
"##,
    ..RuleMeta::DEFAULT
};

pub static RULE: RuleImpl = RuleImpl {
    meta: &META,
    phase: Phase::Local,
    hooks: &[Hook::Resource(&UnsupportedStyleProperty)],
    options: None,
};

/// The properties Perspective writes when it compiles a style class, in
/// byte order: the constants of the enum `StyleAttribute`
/// ([jar] perspective-common, identical in 8.3.3 and 8.3.11). A style
/// object's keys are looked up with the enum's exact `valueOf`; every other
/// key is set aside and left out of the CSS ([gw] verified on 8.3.3 and
/// 8.3.11 by compiling one class per key).
pub(crate) const STYLE_PROPERTIES: &[&str] = &[
    "backgroundAttachment",
    "backgroundClip",
    "backgroundColor",
    "backgroundImage",
    "backgroundPosition",
    "backgroundRepeat",
    "backgroundSize",
    "borderBottomColor",
    "borderBottomLeftRadius",
    "borderBottomRightRadius",
    "borderBottomStyle",
    "borderBottomWidth",
    "borderColor",
    "borderLeftColor",
    "borderLeftStyle",
    "borderLeftWidth",
    "borderRadius",
    "borderRightColor",
    "borderRightStyle",
    "borderRightWidth",
    "borderStyle",
    "borderTopColor",
    "borderTopLeftRadius",
    "borderTopRightRadius",
    "borderTopStyle",
    "borderTopWidth",
    "borderWidth",
    "boxShadow",
    "color",
    "cursor",
    "fill",
    "fontFamily",
    "fontSize",
    "fontStyle",
    "fontVariant",
    "fontWeight",
    "letterSpacing",
    "lineHeight",
    "margin",
    "marginBottom",
    "marginLeft",
    "marginRight",
    "marginTop",
    "opacity",
    "outlineColor",
    "outlineStyle",
    "outlineWidth",
    "overflow",
    "overflowWrap",
    "overflowX",
    "overflowY",
    "padding",
    "paddingBottom",
    "paddingLeft",
    "paddingRight",
    "paddingTop",
    "stroke",
    "strokeWidth",
    "textAlign",
    "textDecoration",
    "textIndent",
    "textJustify",
    "textOverflow",
    "textShadow",
    "textTransform",
    "whiteSpace",
    "wordSpacing",
    "wordWrap",
];

/// Whether Perspective compiles the style class property `key`.
pub(crate) fn is_style_property(key: &str) -> bool {
    STYLE_PROPERTIES.binary_search(&key).is_ok()
}

struct UnsupportedStyleProperty;

impl ResourceRule for UnsupportedStyleProperty {
    fn check_resource(&self, cx: &mut Checker<'_, '_>, data: &ModelData<'_>) {
        let ModelData::StyleClass(s) = data else {
            return;
        };
        let Some(class) = cx.resource().map(|r| r.path.to_string()) else {
            return;
        };
        // Perspective reads the `style` of the base and of every variant
        // the same way, whatever the variant's selector.
        let styles =
            s.base_style
                .map(|v| (v, "base.style".to_owned()))
                .into_iter()
                .chain(s.variants.iter().enumerate().filter_map(|(i, v)| {
                    v.style.map(|style| (style, format!("variants[{i}].style")))
                }));
        for (style, path) in styles {
            report_style(cx, s.file, style, &class, &path);
        }
    }
}

fn report_style(
    cx: &mut Checker<'_, '_>,
    file: FileId,
    style: &Value<'_>,
    class: &str,
    path: &str,
) {
    let Some(object) = style.as_object() else {
        return;
    };
    for member in &object.members {
        let key = member.key();
        if is_style_property(key) {
            continue;
        }
        cx.report_in(
            file,
            member.key.range(),
            format!(
                "`{key}` is not a style class property; Perspective leaves it out of the \
                 compiled class. Set it on the component's `props.style` or in the project's \
                 stylesheet.css."
            ),
        )
        .node_path(format!("{class}.{path}.{key}"));
    }
}

#[cfg(test)]
mod tests {
    use super::STYLE_PROPERTIES;
    use crate::rules::test_support::*;

    fn class(f: Fixture, name: &str, json: &str) -> Fixture {
        f.resource(
            &format!("projects/p/com.inductiveautomation.perspective/style-classes/{name}"),
            &[("style.json", json)],
        )
    }

    #[test]
    fn the_property_list_is_sorted_and_complete() {
        assert_eq!(STYLE_PROPERTIES.len(), 68);
        assert!(STYLE_PROPERTIES.windows(2).all(|w| w[0] < w[1]));
    }

    #[test]
    fn reports_unsupported_base_keys_at_the_key() {
        let f = class(
            Fixture::new(),
            "Brand/Primary",
            r#"{"base": {"style": {"color": "red", "width": "5px", "borderRadius": "4px", "display": "flex"}}}"#,
        );
        let d = f.lint(&["STYLE004"]);
        assert_eq!(flagged(&d), vec!["\"width\"", "\"display\""]);
        assert_eq!(
            d[0].message,
            "`width` is not a style class property; Perspective leaves it out of the compiled \
             class. Set it on the component's `props.style` or in the project's stylesheet.css."
        );
        assert_eq!(
            d[0].node_path.as_deref(),
            Some("Brand/Primary.base.style.width")
        );
    }

    #[test]
    fn reports_keys_in_every_variant_but_not_animation_settings() {
        // On the gateway a hover variant with `width` and `color` compiles
        // to `.psc-variant\/hover:hover { color: blue; }`.
        let f = class(
            Fixture::new(),
            "Blink",
            r#"{
              "base": {
                "style": {"backgroundColor": "red"},
                "animation": {"duration": "2s", "delay": "0s", "direction": "alternate", "iterationCount": "infinite", "timingFunction": "ease", "fillMode": "both"}
              },
              "variants": [
                {"pseudo": "hover", "style": {"width": "5px", "color": "blue"}},
                {"mediaQuery": "max-width: 600px", "style": {"padding": "2px", "gap": "4px"}}
              ]
            }"#,
        );
        let d = f.lint(&["STYLE004"]);
        assert_eq!(flagged(&d), vec!["\"width\"", "\"gap\""]);
        assert_eq!(
            d.iter().map(|d| d.node_path.as_deref()).collect::<Vec<_>>(),
            vec![
                Some("Blink.variants[0].style.width"),
                Some("Blink.variants[1].style.gap")
            ]
        );
    }

    // Exported by Ignition 8.3.3 and 8.3.11. Both classes compile to
    // @keyframes and an animation even with no static style properties.
    #[test]
    fn keyframes_belong_to_the_animation() {
        let f = class(
            Fixture::new(),
            "Pulse",
            r#"{"base": {"animation": {"keyframes": {
                "0%": {"opacity": "0"}, "50%": {"color": "red"}, "100%": {"opacity": "1"}
            }}}}"#,
        );
        let f = class(
            f,
            "PulseOnHover",
            r#"{"base": {}, "variants": [{"pseudo": "hover", "animation": {"keyframes": {
                "0%": {"opacity": "0"}, "50%": {"color": "red"}, "100%": {"opacity": "1"}
            }}}]}"#,
        );
        assert!(f.lint(&["STYLE003", "STYLE004"]).is_empty());
    }

    #[test]
    fn keys_are_exact_and_case_sensitive() {
        let f = class(
            Fixture::new(),
            "Css",
            r#"{"base": {"style": {"background-color": "red", "BackgroundColor": "red", "--accent": "red", "border": "1px solid", "borderColor": "red"}}}"#,
        );
        let d = f.lint(&["STYLE004"]);
        assert_eq!(
            flagged(&d),
            vec![
                "\"background-color\"",
                "\"BackgroundColor\"",
                "\"--accent\"",
                "\"border\""
            ]
        );
    }

    #[test]
    fn every_supported_property_is_fine() {
        let members: Vec<String> = STYLE_PROPERTIES
            .iter()
            .map(|k| format!("\"{k}\": \"1px\""))
            .collect();
        let json = format!(r#"{{"base": {{"style": {{{}}}}}}}"#, members.join(", "));
        let f = class(Fixture::new(), "All", &json);
        assert!(f.lint(&["STYLE004"]).is_empty());
    }

    #[test]
    fn styles_that_are_not_objects_are_skipped() {
        let f = class(
            Fixture::new(),
            "Odd",
            r#"{"base": {"style": "width: 5px"}, "variants": [{"pseudo": "hover"}, {"style": null}, {"style": {"zIndex": "2"}}]}"#,
        );
        let d = f.lint(&["STYLE004"]);
        assert_eq!(flagged(&d), vec!["\"zIndex\""]);
    }

    #[test]
    fn component_styles_are_not_checked() {
        let f = Fixture::view(
            r#"{"root": {"type": "ia.container.flex", "meta": {"name": "root"},
                "props": {"style": {"width": "5px", "display": "flex"}}}}"#,
        );
        assert!(f.lint(&["STYLE004"]).is_empty());
    }
}
