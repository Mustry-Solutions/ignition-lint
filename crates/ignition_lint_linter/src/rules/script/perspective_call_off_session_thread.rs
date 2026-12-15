//! SCR207 perspective-call-off-session-thread.

use std::collections::BTreeMap;

use ignition_lint_project::RunScope;
use ignition_lint_project::library::{LibraryLookup, ParameterKind, SymbolKind};
use ignition_lint_python::ast::{Expr, ExprCall, Stmt};
use ignition_lint_python::visitor::{Visitor, walk_expr, walk_stmt};
use ignition_lint_python_semantic::{BindingKind, Resolution, SemanticModel};
use ignition_lint_stubs::Scope;
use ignition_lint_text::{Ranged, TextRange};
use rustc_hash::FxHashSet;

use crate::checker::Checker;
use crate::diagnostic::Severity;
use crate::options::OptionReader;
use crate::registry::{Category, OptionMeta, OptionType, RuleMeta};
use crate::rule::{Hook, ParsedOptions, Phase, RuleImpl, ScriptRule, ScriptUnit};
use crate::rules::refs::library_uses::library_uses;
use crate::rules::refs::name_stored_elsewhere;
use crate::rules::refs::unknown_library_member::resolve_for_findings;
use crate::rules::script::system_api::{called_function, is_checkable, keyword_names};
use crate::rules::script::{report, semantic, walk_exprs};

pub static META: RuleMeta = RuleMeta {
    code: "SCR207",
    name: "perspective-call-off-session-thread",
    category: Category::Script,
    default_severity: Severity::Warning,
    default_enabled: true,
    summary: "`system.perspective.*` call without `sessionId` in a function that runs on a background thread",
    explanation: r#"## What it does

Reports calls to `system.perspective.*` functions that act on "the
current session or page" without passing `sessionId`, in a function that
certainly runs on a background thread: the function given to
`system.util.invokeAsynchronous`. Such a thread has no Perspective
session attached, so the call fails with `IllegalArgumentException: No
perspective session attached to this thread.` (verified on Ignition
8.3.3 and 8.3.11 for `sendMessage`, `navigate` and `closePopup` from a
view event's `invokeAsynchronous`; `sendMessage` with `sessionId` and
`pageId` works there). The other functions with a `sessionId` parameter
fail the same way: in the 8.3.11 gateway jar, every one of them looks up
the thread's session when no `sessionId` is given (through
`operateOnPage`, `operateOnSession` or `operateOnView`, or `getSession`
for `isAuthorized`, `closeSession` and `vibrateDevice`), and
`print(destination='gateway')` also looks up the page first.

The functions checked are those with a `sessionId` parameter
(`sendMessage`, `navigate`, `openPopup`, `closePopup`, `openDock`,
`download`, `print`, `refresh`, `login`, `logout` and the rest); passing
`sessionId` positionally or by keyword silences the finding. Also
reported: `system.perspective.getProjectInfo`, which reads the current
session's project and has no `sessionId` parameter, so it always fails
there (verified on 8.3.3 and 8.3.11). `getSessionInfo` works without a
session and is not reported; other functions without a `sessionId`
parameter are not reported either.

Only functions the rule can resolve with certainty are followed:

* a `lambda` written as the argument;
* a name that refers to exactly one `def` (not decorated, not a
  generator) or `name = lambda ...` in the script, where no `exec` or
  `from x import *` can rebind it (and, in a library module, no other
  script assigns the module's name).

Calls in that function's body count, including those in loops,
conditions and `try` blocks, and so do the calls in the functions it
calls, when the called name resolves the same way to a function of the
same script (a nested `def` it calls, or a module-level function of the
library module): they run on the same thread. Functions, lambdas and
generator expressions that it only defines are not followed (they run
only if and when something calls them), nor are functions of other
library modules. A call that unpacks `**kwargs` or
`*args` is not reported (it may pass `sessionId`), nor is
`sendMessage` with a literal `scope` other than `"page"`, `"session"`
or `"view"`.

Perspective scripts (events, transforms, change scripts, message
handlers, custom methods, session and page events) and library modules
are checked. Gateway events, WebDev handlers and tag event scripts are
not: they have no session on any thread, and `SCR205` already reports
these calls anywhere in them.

## Why is this bad?

The work runs on a gateway thread that is not the session's, so
`system.perspective.*` cannot find "the current session" and raises.
The exception is raised on the background thread: the user sees nothing
and the message, navigation or popup simply does not happen.

## Example

```python
def runAction(self, event):
    def work():
        rows = system.db.runNamedQuery("Report/Build")
        system.perspective.sendMessage("reportDone", {"rows": len(rows)})
    system.util.invokeAsynchronous(work)
```

Use instead (read the ids while the event still has its session):

```python
def runAction(self, event):
    sessionId = self.session.props.id
    pageId = self.page.props.pageId
    def work():
        rows = system.db.runNamedQuery("Report/Build")
        system.perspective.sendMessage(
            "reportDone", {"rows": len(rows)}, sessionId=sessionId, pageId=pageId
        )
    system.util.invokeAsynchronous(work)
```

## Options

* `async-callbacks` (default `{}`): project library functions that run
  some of their arguments on a background thread, for helpers that wrap
  `system.util.invokeAsynchronous`. Each key is the function's full
  library path, each value the names of the parameters whose function
  runs off the session thread:
  `async-callbacks = { "shop.ui.background.run" = ["work", "onDone"] }`.
  An argument passed by keyword is matched by name; a positional argument
  is matched when the library function's signature is known (a plain
  function of the project library).
"#,
    options: &[OptionMeta {
        name: "async-callbacks",
        ty: OptionType::Table,
        default: "{}",
        description: "Library functions (full path) and the names of their parameters whose function runs on a background thread.",
    }],
    ..RuleMeta::DEFAULT
};

pub static RULE: RuleImpl = RuleImpl {
    meta: &META,
    phase: Phase::Project,
    hooks: &[Hook::Script(&PerspectiveCallOffSessionThread)],
    options: Some(parse_options),
};

struct Options {
    /// Library function path to the names of its background parameters.
    async_callbacks: BTreeMap<String, Vec<String>>,
}

fn is_identifier(s: &str) -> bool {
    let mut chars = s.chars();
    chars
        .next()
        .is_some_and(|c| c.is_ascii_alphabetic() || c == '_')
        && chars.all(|c| c.is_ascii_alphanumeric() || c == '_')
}

fn parse_options(r: &OptionReader<'_>) -> Result<ParsedOptions, String> {
    let mut async_callbacks = BTreeMap::new();
    for (key, value) in r.table("async-callbacks")? {
        // A library function lives in a module: `package.function` at
        // least.
        if !key.contains('.') || !key.split('.').all(is_identifier) {
            return Err(format!(
                "`async-callbacks` of SCR207: `{key}` is not a library function path (`package.module.function`)"
            ));
        }
        let names = value
            .as_string_list()
            .filter(|l| l.iter().all(|n| is_identifier(n)))
            .ok_or_else(|| {
                format!("`async-callbacks` of SCR207: the value of `{key}` must be an array of parameter names")
            })?;
        if names.is_empty() {
            return Err(format!(
                "`async-callbacks` of SCR207: `{key}` lists no parameter names, so it never matches"
            ));
        }
        async_callbacks.insert(key, names.into_iter().map(str::to_owned).collect());
    }
    Ok(Box::new(Options { async_callbacks }))
}

struct PerspectiveCallOffSessionThread;

/// A function that runs on a background thread, and why.
struct Background<'s> {
    /// The function passed to the background thread.
    callable: &'s Expr,
    /// What runs it: `system.util.invokeAsynchronous` or a helper path.
    runner: String,
}

impl ScriptRule for PerspectiveCallOffSessionThread {
    fn check_script(&self, cx: &mut Checker<'_, '_>, unit: &ScriptUnit<'_, '_>) {
        // Gateway, WebDev and tag scripts have no session on any thread
        // (`SCR205`); `system.perspective` does not exist in Vision.
        if !matches!(
            unit.script.run_scope,
            RunScope::PerspectiveComponent | RunScope::PerspectiveSession | RunScope::Library
        ) {
            return;
        }
        let Some(model) = semantic(cx, unit) else {
            return;
        };
        let mut background = Vec::new();
        walk_exprs(&unit.parsed.module.body, &mut |e| {
            let Expr::Call(call) = e else { return };
            if called_function(model, call).is_some_and(|(p, _)| p == INVOKE_ASYNCHRONOUS)
                && let Some(callable) = argument(call, 0, "function")
            {
                background.push(Background {
                    callable,
                    runner: format!("`{INVOKE_ASYNCHRONOUS}`"),
                });
            }
        });
        helper_callables(cx, unit, &mut background);

        // A function the background function calls runs on the same
        // thread: follow calls of functions of this script, once each.
        let mut seen: FxHashSet<TextRange> = FxHashSet::default();
        let mut found: Vec<(TextRange, String, TextRange)> = Vec::new();
        let mut work: Vec<(Body<'_>, &Background<'_>)> = background
            .iter()
            .filter_map(|b| Some((resolve_callable(cx, unit, model, b.callable)?, b)))
            .collect();
        work.reverse();
        while let Some((body, b)) = work.pop() {
            if !seen.insert(body.range()) {
                continue;
            }
            let mut calls = Vec::new();
            body.visit(&mut Calls(&mut calls));
            let mut called = Vec::new();
            for call in calls {
                if let Some(message) = problem(model, call, &b.runner) {
                    found.push((call.range, message, b.callable.range()));
                } else if let Some(callee) = resolve_callable(cx, unit, model, &call.func) {
                    called.push((callee, b));
                }
            }
            work.extend(called.into_iter().rev());
        }
        let file = unit.file;
        for (range, message, callable) in found {
            let label = unit.script.file_range(callable);
            let _ = report(cx, unit, range, message).label(
                file,
                label,
                "this function runs on a background thread",
            );
        }
    }
}

const INVOKE_ASYNCHRONOUS: &str = "system.util.invokeAsynchronous";

/// The argument of `call` at `position` or passed as `keyword`.
fn argument<'s>(call: &'s ExprCall, position: usize, keyword: &str) -> Option<&'s Expr> {
    call.keywords
        .iter()
        .find(|k| k.arg.as_str() == keyword)
        .map(|k| &k.value)
        .or_else(|| call.args.get(position))
}

/// The callables passed to the library functions listed in
/// `async-callbacks`.
fn helper_callables<'s>(
    cx: &Checker<'_, '_>,
    unit: &ScriptUnit<'s, '_>,
    out: &mut Vec<Background<'s>>,
) {
    let options: &Options = cx.options();
    if options.async_callbacks.is_empty() {
        return;
    }
    let (Some(uses), Some((index, project))) = (library_uses(cx, unit), cx.project_index()) else {
        return;
    };
    for u in uses {
        let Some(call) = u.call else { continue };
        let lookup = resolve_for_findings(index, project, &u.dotted);
        // The function the call reaches, by its own path when the library
        // resolves it (through imports of other library modules), else as
        // written.
        let (path, signature) = match &lookup {
            LibraryLookup::Symbol {
                resource,
                symbol,
                rest: 0,
            } => {
                let module = cx.workspace().resource(*resource).path.replace('/', ".");
                let signature = match &symbol.kind {
                    SymbolKind::Function(s) => Some(s),
                    _ => None,
                };
                (format!("{module}.{}", symbol.name), signature)
            }
            _ => (u.dotted.clone(), None),
        };
        let Some(names) = options
            .async_callbacks
            .get(&path)
            .or_else(|| options.async_callbacks.get(&u.dotted))
        else {
            continue;
        };
        for name in names {
            let by_keyword = call
                .keywords
                .iter()
                .find(|k| k.arg.as_str() == name)
                .map(|k| &k.value);
            let by_position = || {
                let position = signature?
                    .params
                    .iter()
                    .take_while(|p| p.kind == ParameterKind::Positional)
                    .position(|p| p.name == *name)?;
                call.args.get(position)
            };
            if let Some(callable) = by_keyword.or_else(by_position) {
                out.push(Background {
                    callable,
                    runner: format!("`{path}`, listed in `async-callbacks`"),
                });
            }
        }
    }
}

/// The code a background function runs.
enum Body<'s> {
    Def(&'s [Stmt], TextRange),
    Lambda(&'s Expr, TextRange),
}

impl<'s> Body<'s> {
    fn range(&self) -> TextRange {
        match self {
            Body::Def(_, r) | Body::Lambda(_, r) => *r,
        }
    }

    fn visit(&self, v: &mut impl Visitor<'s>) {
        match self {
            Body::Def(body, _) => body.iter().for_each(|s| v.visit_stmt(s)),
            Body::Lambda(e, _) => v.visit_expr(e),
        }
    }

    /// Whether calling the function runs none of it: it is a generator.
    fn is_generator(&self) -> bool {
        let mut yields = Yields(false);
        self.visit(&mut yields);
        yields.0
    }
}

/// What `callable` runs, when it is certain: a lambda literal, or a name
/// whose only binding is a plain `def` or `name = lambda ...`.
fn resolve_callable<'s>(
    cx: &Checker<'_, '_>,
    unit: &ScriptUnit<'s, '_>,
    model: &SemanticModel<'s>,
    callable: &'s Expr,
) -> Option<Body<'s>> {
    let body = match callable {
        Expr::Lambda(l) => Body::Lambda(&l.body, l.range),
        Expr::Name(n) => {
            let r = model.reference_at(n.range)?;
            if !matches!(
                r.resolution,
                Resolution::Local | Resolution::Free(_) | Resolution::Global
            ) || r.maybe_unbound
                || model.is_dynamic_chain(r.scope)
            {
                return None;
            }
            let mut bindings = r.bindings.iter();
            let (Some(id), None) = (bindings.next(), bindings.next()) else {
                return None;
            };
            let b = model.binding(*id);
            if model.is_dynamic_chain(b.scope) {
                return None;
            }
            // Another script may replace a library module's function.
            if r.resolution == Resolution::Global
                && unit.script.run_scope == RunScope::Library
                && name_stored_elsewhere(cx, b.name)
            {
                return None;
            }
            match (b.kind, b.stmt, b.value) {
                (BindingKind::FunctionDef, Some(Stmt::FunctionDef(f)), _)
                    if f.decorator_list.is_empty() =>
                {
                    Body::Def(&f.body, f.range)
                }
                (BindingKind::Assignment, _, Some(Expr::Lambda(l))) if !b.unpacked => {
                    Body::Lambda(&l.body, l.range)
                }
                _ => return None,
            }
        }
        _ => return None,
    };
    (!body.is_generator()).then_some(body)
}

/// The message for `call` when it needs the session it does not have.
fn problem(model: &SemanticModel<'_>, call: &ExprCall, runner: &str) -> Option<String> {
    let (path, function) = called_function(model, call)?;
    let name = path.strip_prefix("system.perspective.")?;
    if name == "getProjectInfo" {
        return Some(format!(
            "`{path}` fails here: this function runs on a background thread ({runner}), which has no Perspective session, and `getProjectInfo` cannot be given one"
        ));
    }
    if !is_checkable(call) {
        return None;
    }
    let overload = function.variant(Scope::Gateway)?.keyword_overload()?;
    let index = overload
        .params
        .iter()
        .position(|p| p.name == Some("sessionId"))?;
    if call.args.len() > index || keyword_names(call).contains(&"sessionId") {
        return None;
    }
    if name == "sendMessage"
        && let Some(Expr::Str(s)) = argument(call, 2, "scope")
        && !matches!(s.s.as_str(), Some("page" | "session" | "view"))
    {
        return None;
    }
    Some(format!(
        "`{path}` without `sessionId` fails here: this function runs on a background thread ({runner}), which has no Perspective session"
    ))
}

/// Collects the calls a function body makes when it runs: not those in
/// nested functions, lambdas or generator expressions (decorators,
/// defaults and a generator expression's first iterable do run).
struct Calls<'v, 's>(&'v mut Vec<&'s ExprCall>);

impl<'s> Visitor<'s> for Calls<'_, 's> {
    fn visit_stmt(&mut self, stmt: &'s Stmt) {
        not_nested(self, stmt);
    }

    fn visit_expr(&mut self, expr: &'s Expr) {
        if let Expr::Call(c) = expr {
            self.0.push(c);
        }
        not_nested_expr(self, expr);
    }
}

/// Whether a function body yields (in its own code).
struct Yields(bool);

impl<'s> Visitor<'s> for Yields {
    fn visit_stmt(&mut self, stmt: &'s Stmt) {
        not_nested(self, stmt);
    }

    fn visit_expr(&mut self, expr: &'s Expr) {
        if matches!(expr, Expr::Yield(_)) {
            self.0 = true;
        }
        not_nested_expr(self, expr);
    }
}

fn not_nested<'s>(v: &mut impl Visitor<'s>, stmt: &'s Stmt) {
    match stmt {
        Stmt::FunctionDef(f) => {
            f.decorator_list.iter().for_each(|d| v.visit_expr(d));
            f.args.defaults.iter().for_each(|d| v.visit_expr(d));
        }
        _ => walk_stmt(v, stmt),
    }
}

fn not_nested_expr<'s>(v: &mut impl Visitor<'s>, expr: &'s Expr) {
    match expr {
        Expr::Lambda(l) => l.args.defaults.iter().for_each(|d| v.visit_expr(d)),
        Expr::GeneratorExp(g) => {
            if let Some(first) = g.generators.first() {
                v.visit_expr(&first.iter);
            }
        }
        _ => walk_expr(v, expr),
    }
}

#[cfg(test)]
mod tests {
    use crate::rules::script::testing::*;

    const RULE: &str = "SCR207";

    /// Verified on Ignition 8.3.3 and 8.3.11: from a view event's
    /// `invokeAsynchronous`, `sendMessage`, `navigate`, `closePopup` and
    /// `getProjectInfo` raise "No perspective session attached to this
    /// thread."; `sendMessage` with `sessionId` and `pageId` and
    /// `getSessionInfo` work.
    #[test]
    fn calls_in_an_invoked_def() {
        let body = "\tdef work():\n\t\tsystem.perspective.sendMessage('m', {})\n\t\tsystem.perspective.navigate('/x')\n\t\tsystem.perspective.closePopup('p')\n\t\tsystem.perspective.getProjectInfo()\n\t\tsystem.perspective.sendMessage('m', {}, sessionId\u{3d}s, pageId\u{3d}p)\n\t\tsystem.perspective.getSessionInfo()\n\tsystem.util.invokeAsynchronous(work)";
        assert_eq!(
            flagged_everywhere(RULE, body),
            [
                "system.perspective.sendMessage('m', {})",
                "system.perspective.navigate('/x')",
                "system.perspective.closePopup('p')",
                "system.perspective.getProjectInfo()",
            ]
        );
        let d = view(ViewScript::Action, body).lint(&[RULE]);
        assert_eq!(
            messages(&d)[0],
            "`system.perspective.sendMessage` without `sessionId` fails here: this function runs on a background thread (`system.util.invokeAsynchronous`), which has no Perspective session"
        );
        assert!(messages(&d)[3].contains("`getProjectInfo` cannot be given one"));
        assert_eq!(d[0].labels.len(), 1);
    }

    #[test]
    fn lambdas_and_keyword_function() {
        let d = lint_module(
            RULE,
            "def go(s):\n    system.util.invokeAsynchronous(lambda: system.perspective.navigate('/a'))\n    system.util.invokeAsynchronous(function\u{3d}lambda: system.perspective.refresh())\n    w = lambda: system.perspective.openPopup('i', 'V')\n    system.util.invokeAsynchronous(w, description\u{3d}'x')\n    system.util.invokeAsynchronous(lambda: system.perspective.navigate('/b', sessionId\u{3d}s))\n",
        );
        assert_eq!(
            flagged(&d),
            [
                "system.perspective.navigate('/a')",
                "system.perspective.refresh()",
                "system.perspective.openPopup('i', 'V')",
            ]
        );
    }

    #[test]
    fn session_given_positionally_or_unpacked() {
        // sendMessage(messageType, payload, scope, sessionId, pageId).
        let d = lint_module(
            RULE,
            "def go(s, kw, a):\n    def work():\n        system.perspective.sendMessage('m', {}, 'session', s)\n        system.perspective.sendMessage('m', {}, 'session')\n        system.perspective.sendMessage('m', **kw)\n        system.perspective.navigate(*a)\n    system.util.invokeAsynchronous(work)\n",
        );
        assert_eq!(
            flagged(&d),
            ["system.perspective.sendMessage('m', {}, 'session')"]
        );
    }

    #[test]
    fn send_message_scopes() {
        let d = lint_module(
            RULE,
            "def go(sc):\n    def work():\n        system.perspective.sendMessage('m', scope\u{3d}'page')\n        system.perspective.sendMessage('m', scope\u{3d}'view')\n        system.perspective.sendMessage('m', scope\u{3d}sc)\n        system.perspective.sendMessage('m', {}, 'gateway')\n        system.perspective.sendMessage('m', scope\u{3d}'gateway')\n    system.util.invokeAsynchronous(work)\n",
        );
        assert_eq!(
            flagged(&d),
            [
                "system.perspective.sendMessage('m', scope='page')",
                "system.perspective.sendMessage('m', scope='view')",
                "system.perspective.sendMessage('m', scope=sc)",
            ]
        );
    }

    #[test]
    fn calls_on_the_event_thread_are_not_reported() {
        assert!(
            flagged_everywhere(
                RULE,
                "\tsystem.perspective.sendMessage('m')\n\tdef later():\n\t\tsystem.perspective.navigate('/x')\n\tlater()\n\tsystem.util.invokeLater(later)"
            )
            .is_empty()
        );
    }

    #[test]
    fn functions_called_on_the_background_thread() {
        let d = lint_module(
            RULE,
            "def helper(s):\n    system.perspective.print('a')\n    system.perspective.print('b', sessionId\u{3d}s)\n    again(s)\ndef again(s):\n    system.perspective.refresh()\n    helper(s)\ndef go(s):\n    def inner():\n        system.perspective.navigate('/x')\n    def work():\n        inner()\n        helper(s)\n    system.util.invokeAsynchronous(work)\n    helper(s)\n",
        );
        assert_eq!(
            flagged(&d),
            [
                "system.perspective.print('a')",
                "system.perspective.refresh()",
                "system.perspective.navigate('/x')",
            ]
        );
    }

    #[test]
    fn nested_functions_are_not_followed() {
        let d = lint_module(
            RULE,
            "def go():\n    def work():\n        def inner():\n            system.perspective.navigate('/a')\n        f \u{3d} lambda: system.perspective.navigate('/b')\n        g \u{3d} (system.perspective.navigate(x) for x in system.perspective.getProjectInfo().views)\n        class C(object):\n            system.perspective.refresh()\n        return inner\n    system.util.invokeAsynchronous(work)\n",
        );
        // The class body and a generator's first iterable run in `work`.
        assert_eq!(
            flagged(&d),
            [
                "system.perspective.getProjectInfo()",
                "system.perspective.refresh()",
            ]
        );
    }

    #[test]
    fn unresolvable_callables_are_not_followed() {
        for code in [
            // A parameter, an attribute, a call result.
            "def go(work):\n    system.util.invokeAsynchronous(work)\n",
            "def go(self):\n    system.util.invokeAsynchronous(self.work)\n",
            "def go():\n    system.util.invokeAsynchronous(make())\n",
            // Two definitions, a decorated one, a generator.
            "def go(c):\n    if c:\n        def work(): system.perspective.navigate('/a')\n    else:\n        def work(): pass\n    system.util.invokeAsynchronous(work)\n",
            "def go():\n    @deco\n    def work(): system.perspective.navigate('/a')\n    system.util.invokeAsynchronous(work)\n",
            "def go():\n    def work():\n        system.perspective.navigate('/a')\n        yield 1\n    system.util.invokeAsynchronous(work)\n",
            // `exec` may rebind the name.
            "def go(src):\n    def work(): system.perspective.navigate('/a')\n    exec src\n    system.util.invokeAsynchronous(work)\n",
        ] {
            assert!(lint_module(RULE, code).is_empty(), "{code}");
        }
    }

    #[test]
    fn module_level_functions_of_a_library() {
        let d = lint_module(
            RULE,
            "def work():\n    system.perspective.navigate('/a')\ndef go():\n    system.util.invokeAsynchronous(work)\n    system.util.invokeAsynchronous(work)\n",
        );
        // Reported once, however often it is passed.
        assert_eq!(flagged(&d), ["system.perspective.navigate('/a')"]);
        // Another script replaces the function.
        let f = with_library(
            library(
                "m",
                "def work():\n    system.perspective.navigate('/a')\ndef go():\n    system.util.invokeAsynchronous(work)\n",
            ),
            "other",
            "def patch(f):\n    m.work \u{3d} f\n",
        );
        assert!(f.lint(&[RULE]).is_empty());
    }

    #[test]
    fn session_events_are_checked_gateway_scripts_are_not() {
        let code = "def onStartup(session):\n\tdef work():\n\t\tsystem.perspective.navigate('/x')\n\tsystem.util.invokeAsynchronous(work)\n";
        let d = session_event(code).lint(&[RULE]);
        assert_eq!(flagged(&d), ["system.perspective.navigate('/x')"]);
        // SCR205 reports these.
        let d = gateway_timer(
            "def handleTimerEvent():\n\tsystem.util.invokeAsynchronous(lambda: system.perspective.navigate('/x'))\n",
        )
        .lint(&[RULE]);
        assert!(d.is_empty());
    }

    const HELPER: &str = "def run(component, work, onDone\u{3d}None, title\u{3d}''):\n    system.util.invokeAsynchronous(work)\n";
    const OPTION: &str = r#"async-callbacks = { "shop.ui.background.run" = ["work", "onDone"] }"#;

    #[test]
    fn helpers_listed_in_async_callbacks() {
        let f = with_library(
            library("shop/ui/background", HELPER),
            "app/main",
            "from shop.ui.background import run as bg\ndef click(self):\n    def work():\n        system.perspective.navigate('/a')\n    def done(result):\n        system.perspective.sendMessage('done')\n    def title():\n        system.perspective.refresh()\n    shop.ui.background.run(self, work, done, title)\n    bg(self, onDone\u{3d}lambda r: system.perspective.closePopup('p'), work\u{3d}work)\n",
        );
        assert!(f.lint(&[RULE]).is_empty());
        let d = f.lint_with(&[(RULE, OPTION)]);
        assert_eq!(
            flagged(&d),
            [
                "system.perspective.navigate('/a')",
                "system.perspective.sendMessage('done')",
                "system.perspective.closePopup('p')",
            ]
        );
        assert_eq!(
            messages(&d)[0],
            "`system.perspective.navigate` without `sessionId` fails here: this function runs on a background thread (`shop.ui.background.run`, listed in `async-callbacks`), which has no Perspective session"
        );
    }

    #[test]
    fn helpers_in_view_scripts_and_unknown_signatures() {
        let f = library("shop/ui/background", HELPER).with_view(
            "Main",
            &view_json(
                ViewScript::Action,
                "\tdef work():\n\t\tsystem.perspective.navigate('/a')\n\tshop.ui.background.run(self, work)",
            ),
        );
        let d = f.lint_with(&[(RULE, OPTION)]);
        assert_eq!(decoded_flagged(&d), ["system.perspective.navigate('/a')"]);
        // The helper's signature is not known (two definitions): keywords
        // only.
        let f = library(
            "shop/ui/background",
            "if X:\n    def run(component, work): pass\nelse:\n    def run(component, work): pass\n",
        )
        .with_view(
            "Main",
            &view_json(
                ViewScript::Action,
                "\tdef work():\n\t\tsystem.perspective.navigate('/a')\n\tshop.ui.background.run(self, work)\n\tshop.ui.background.run(self, work\u{3d}work)",
            ),
        );
        let d = f.lint_with(&[(RULE, OPTION)]);
        assert_eq!(decoded_flagged(&d), ["system.perspective.navigate('/a')"]);
    }

    #[test]
    fn invalid_options() {
        use super::{META, parse_options};
        use crate::options::OptionReader;
        let values = crate::rules::test_support::options_from_toml(OPTION);
        assert!(parse_options(&OptionReader::new(&META, &values)).is_ok());
        for bad in [
            r#"async-callbacks = { "shop..run" = ["work"] }"#,
            r#"async-callbacks = { "shop.run" = "work" }"#,
            r#"async-callbacks = { "shop.run" = ["a-b"] }"#,
            r#"async-callbacks = ["shop.run"]"#,
        ] {
            let values = crate::rules::test_support::options_from_toml(bad);
            assert!(
                parse_options(&OptionReader::new(&META, &values)).is_err(),
                "{bad}"
            );
        }
    }

    #[test]
    fn option_entries_that_can_never_match() {
        use super::{META, parse_options};
        use crate::options::OptionReader;
        for (bad, error) in [
            (
                r#"async-callbacks = { "run" = ["work"] }"#,
                "`async-callbacks` of SCR207: `run` is not a library function path (`package.module.function`)",
            ),
            (
                r#"async-callbacks = { "shop.run" = [] }"#,
                "`async-callbacks` of SCR207: `shop.run` lists no parameter names, so it never matches",
            ),
        ] {
            let values = crate::rules::test_support::options_from_toml(bad);
            assert_eq!(
                parse_options(&OptionReader::new(&META, &values)).err(),
                Some(error.to_owned()),
                "{bad}"
            );
        }
    }
}
