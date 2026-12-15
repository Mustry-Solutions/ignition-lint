//! Shared helpers of the `system.*` rules (`SCR201` to `SCR205`): which
//! scope a script runs in and which `system.*` path an expression names.

use ignition_lint_project::RunScope;
use ignition_lint_python::ast::{Expr, ExprCall};
use ignition_lint_python_semantic::SemanticModel;
use ignition_lint_stubs::{ArityError, Function, Member, OverloadKind, Scope, Scopes};

use crate::rule::ScriptUnit;

/// The scripting scope a script runs in, or `None` for library modules,
/// which run in the scope of whatever imports them (format spec 3.1).
///
/// Perspective scripts (component, view and session level), gateway
/// events, tag events and WebDev handlers all run in the gateway; Vision
/// client scripts run in the Vision Client.
pub fn script_scope(unit: &ScriptUnit<'_, '_>) -> Option<Scope> {
    match unit.script.run_scope {
        RunScope::PerspectiveComponent
        | RunScope::PerspectiveSession
        | RunScope::Gateway
        | RunScope::Tag => Some(Scope::Gateway),
        RunScope::VisionClient => Some(Scope::Client),
        RunScope::Library => None,
    }
}

/// `scopes` in words: `the gateway`, `the Vision Client and the Designer`.
pub fn scope_names(scopes: Scopes) -> String {
    let names: Vec<&str> = scopes
        .iter()
        .map(|s| match s {
            Scope::Gateway => "the gateway",
            Scope::Client => "the Vision Client",
            Scope::Designer => "the Designer",
        })
        .collect();
    match names.as_slice() {
        [] => String::new(),
        [one] => (*one).to_owned(),
        [init @ .., last] => format!("{} and {last}", init.join(", ")),
    }
}

/// The `system.*` path `expr` refers to, following imports and aliases
/// (`db = system.db` makes `db.runQuery` name `system.db.runQuery`). The
/// legacy alias `fpmi` is reported as `system`. `None` when the expression
/// is not (provably) the scripting API: a local `system = ...` that is not
/// an alias of it is not the API.
pub fn system_path(model: &SemanticModel<'_>, expr: &Expr) -> Option<String> {
    if !matches!(expr, Expr::Attribute(_) | Expr::Name(_)) {
        return None;
    }
    let q = model.qualified_name(expr)?;
    if q == "system" || q.starts_with("system.") {
        return Some(q);
    }
    let rest = q.strip_prefix("fpmi")?;
    (rest.is_empty() || rest.starts_with('.')).then(|| format!("system{rest}"))
}

/// The `system.*` function a call calls, with its path as written
/// (resolved through aliases).
pub fn called_function(
    version: ignition_lint_stubs::IgnitionVersion,
    model: &SemanticModel<'_>,
    call: &ExprCall,
) -> Option<(String, &'static Function)> {
    let path = system_path(model, &call.func)?;
    let function = version.system_function(&path)?;
    Some((path, function))
}

/// Whether the call's arguments can be counted: no `*args` or `**kwargs`
/// unpacking.
pub fn is_checkable(call: &ExprCall) -> bool {
    call.starargs.is_none() && call.kwargs.is_none()
}

/// Whether the stubs cannot judge the function's argument counts: an
/// overload accepts anything as far as the stubs know (`Unchecked`), or a
/// plain Java overload ends in an array parameter, which Jython may also
/// accept as Java varargs (a variable number of trailing arguments).
pub fn has_unchecked_overload(function: &Function) -> bool {
    function.variants.iter().any(|v| {
        v.overloads.iter().any(|o| match o.kind {
            OverloadKind::Unchecked => true,
            OverloadKind::Positional => o
                .params
                .last()
                .and_then(|p| p.ty)
                .is_some_and(|t| t.ends_with("[]")),
            _ => false,
        })
    })
}

/// The keyword names of a call.
pub fn keyword_names(call: &ExprCall) -> Vec<&str> {
    call.keywords.iter().map(|k| k.arg.as_str()).collect()
}

/// A call to a `system.*` function that matches none of its overloads.
pub struct ArityProblem {
    /// What to point at: the offending keyword, or the whole call.
    pub range: ignition_lint_text::TextRange,
    pub message: String,
    /// An unknown keyword or keywords passed to a function that takes
    /// none (`SCR203`); otherwise a count problem (`SCR202`).
    pub keyword: bool,
    pub partial: bool,
}

/// No verdict when the call cannot be checked or belongs to the scope rule.
/// A Java keyword parser may silently ignore a name outside its signature.
fn signature<'k>(
    function: &Function,
    scope: Option<Scope>,
    count: usize,
    keywords: &[&'k str],
) -> Option<Result<(), (ArityError<'k>, bool)>> {
    if has_unchecked_overload(function) {
        return None;
    }
    let mut first_error = None;
    let mut keyword_overloads = false;
    for variant in function.variants {
        if scope.is_some_and(|s| !variant.scopes.contains(s)) {
            continue;
        }
        keyword_overloads |= variant
            .overloads
            .iter()
            .any(|o| matches!(o.kind, OverloadKind::Keyword));
        match ignition_lint_stubs::check_call(variant, count, keywords) {
            Ok(()) => return Some(Ok(())),
            Err(e) => {
                first_error.get_or_insert(e);
            }
        }
    }
    first_error.map(|e| Err((e, keyword_overloads)))
}

/// Checks every countable call to a `system.*` function in the script
/// against the overloads of the scope(s) the script runs in. Library
/// modules run in their caller's scope: a call is only a problem when it
/// fails in every scope where the function exists.
pub fn arity_problems(
    version: ignition_lint_stubs::IgnitionVersion,
    model: &SemanticModel<'_>,
    unit: &ScriptUnit<'_, '_>,
) -> Vec<ArityProblem> {
    let scope = script_scope(unit);
    let mut out = Vec::new();
    crate::rules::script::walk_exprs(&unit.parsed.module.body, &mut |e| {
        let Expr::Call(call) = e else { return };
        if !is_checkable(call) {
            return;
        }
        let Some((path, function)) = called_function(version, model, call) else {
            return;
        };
        let keywords = keyword_names(call);
        let check = |f: &Function| signature(f, scope, call.args.len(), &keywords);
        let Some(current) = check(function) else {
            return;
        };
        let difference = || {
            let history = version.family().member_history(&path);
            crate::rules::helpers::patch_difference(history, |member| {
                let Member::Function(f) = member? else {
                    return None;
                };
                check(f).map(|result| result.is_ok())
            })
        };
        let (error, keyword_overloads, partial) = if version == version.family()
            && let Some((yes, no)) = difference()
        {
            let Some(Err((e, java))) = no.system_function(&path).and_then(check) else {
                return;
            };
            (e, java, Some((yes, no)))
        } else {
            let Err((e, java)) = current else { return };
            (e, java, None)
        };
        let keyword_range = |name: &str| {
            call.keywords
                .iter()
                .find(|k| k.arg.as_str() == name)
                .map(|k| k.arg.range)
        };
        let (keyword, range) = match &error {
            ArityError::NotInScope => return,
            // Some `@KeywordArgs` functions read their arguments into a map
            // (`PyArgumentMap`) that ignores unknown keywords and lets a
            // keyword replace a positional value; only those parsed with
            // `PyArgParser` reject them, and the stubs do not say which.
            ArityError::DuplicateArgument { .. } if keyword_overloads => return,
            ArityError::UnknownKeyword { .. }
                if keyword_overloads
                    && partial.is_none()
                    && !ignition_lint_stubs::IgnitionVersion::EXACT.iter().any(|v| {
                        matches!(v.system_function(&path).and_then(check), Some(Ok(())))
                    }) =>
            {
                return;
            }
            ArityError::KeywordsNotAccepted { keyword }
            | ArityError::UnknownKeyword { keyword } => (true, keyword_range(keyword)),
            ArityError::DuplicateArgument { name } => (false, keyword_range(name)),
            _ => (false, None),
        };
        out.push(ArityProblem {
            range: range.unwrap_or(call.range),
            message: match partial {
                Some((yes, no)) => format!(
                    "Call to `{path}` matches Ignition {yes}. In {no} the signature reports {error}"
                ),
                None if keyword_overloads && keyword => {
                    format!("Call to `{path}` in Ignition {version}: {error}")
                }
                None => format!("Call to `{path}`: {error}"),
            },
            keyword,
            partial: partial.is_some(),
        });
    });
    out
}
