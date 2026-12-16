//! SCR207 perspective-call-off-session-thread.

use std::cell::RefCell;
use std::collections::BTreeMap;
use std::rc::Rc;

use ignition_lint_project::RunScope;
use ignition_lint_project::library::{LibraryLookup, ParameterKind, SymbolKind};
use ignition_lint_python::ast::{
    Arguments, Expr, ExprCall, ExprDictComp, ExprGeneratorExp, ExprListComp, ExprSetComp, Stmt,
    StmtIf, StmtWhile,
};
use ignition_lint_python::visitor::{Visitor, walk_expr, walk_stmt};
use ignition_lint_python_semantic::{BindingKind, Resolution, SemanticModel};
use ignition_lint_stubs::Scope;
use ignition_lint_text::{Ranged, TextRange};
use rustc_hash::{FxHashMap, FxHashSet};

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
library module): they run on the same thread. Two kinds of calls in
these functions are left out. Unreachable calls (after a `return` or
`raise`) never run. Calls under a test that reads one of the function's
own parameters run only for some callers: in an `if` or `while`, in
`x if test else y`, or after that operand of `and` / `or`. Also left out
is the rest of the block after such an `if` or `while` that can `return`
or `raise`. This keeps quiet on a helper that passes `sessionId` when it
is given one and calls without it otherwise:

```python
def notify(msg, sessionId=None):
    if sessionId is None:
        system.perspective.sendMessage("note", {"msg": msg})
    else:
        system.perspective.sendMessage("note", {"msg": msg}, sessionId=sessionId)
```

The exception is a callback that option `result-callbacks` says its
helper calls with results of its own. There the helper gives the
required parameters, not code that chooses the path, so a call under a
test of one of them fails whenever it runs and is reported, as in
`if result: system.perspective.closePopup("p")` in an `onDone`. This
applies only to a lambda, or to a function no other code of the script
names and other scripts cannot reach (not a module-level function of a
library module): one the script also calls itself may choose the path.
A test of a parameter whose value the callback passes on as `sessionId`
is still left out: by keyword to any call, by position to a
`system.perspective` function, to a parameter named `sessionId` of a
function of another library module, to a parameter of a function of the
script that passes it on the same way, or in an unpacked `*args` or
`**kwargs`, read directly or through names assigned from it (also as a
loop or comprehension variable). So is a test of a parameter with a default (it
may keep it) or of `*args` and `**kwargs`.

Functions, lambdas and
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
* `result-callbacks` (default `{}`): parameters listed in
  `async-callbacks` whose function the helper calls with arguments of its
  own (its results), never with values its caller passed through:
  `result-callbacks = { "shop.ui.background.run" = ["onDone"] }`. Such a
  function's calls under a test of its required parameters are reported
  too (see above). Leave out a parameter the helper may call with its
  caller's arguments, such as `work(*args)`.
"#,
    options: &[
        OptionMeta {
            name: "async-callbacks",
            ty: OptionType::Table,
            default: "{}",
            description: "Library functions (full path) and the names of their parameters whose function runs on a background thread.",
        },
        OptionMeta {
            name: "result-callbacks",
            ty: OptionType::Table,
            default: "{}",
            description: "Parameters listed in `async-callbacks` whose function the helper calls with its own results.",
        },
    ],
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
    /// The same, for the parameters whose function the helper calls with
    /// its own results.
    result_callbacks: BTreeMap<String, Vec<String>>,
}

fn is_identifier(s: &str) -> bool {
    let mut chars = s.chars();
    chars
        .next()
        .is_some_and(|c| c.is_ascii_alphabetic() || c == '_')
        && chars.all(|c| c.is_ascii_alphanumeric() || c == '_')
}

/// A table of library function paths to parameter names.
fn parameter_table(
    r: &OptionReader<'_>,
    option: &str,
) -> Result<BTreeMap<String, Vec<String>>, String> {
    let mut out = BTreeMap::new();
    for (key, value) in r.table(option)? {
        // A library function lives in a module: `package.function` at
        // least.
        if !key.contains('.') || !key.split('.').all(is_identifier) {
            return Err(format!(
                "`{option}` of SCR207: `{key}` is not a library function path (`package.module.function`)"
            ));
        }
        let names = value
            .as_string_list()
            .filter(|l| l.iter().all(|n| is_identifier(n)))
            .ok_or_else(|| {
                format!(
                    "`{option}` of SCR207: the value of `{key}` must be an array of parameter names"
                )
            })?;
        if names.is_empty() {
            return Err(format!(
                "`{option}` of SCR207: `{key}` lists no parameter names, so it never matches"
            ));
        }
        out.insert(key, names.into_iter().map(str::to_owned).collect());
    }
    Ok(out)
}

fn parse_options(r: &OptionReader<'_>) -> Result<ParsedOptions, String> {
    let async_callbacks = parameter_table(r, "async-callbacks")?;
    let result_callbacks = parameter_table(r, "result-callbacks")?;
    for (key, names) in &result_callbacks {
        for name in names {
            if !async_callbacks.get(key).is_some_and(|l| l.contains(name)) {
                return Err(format!(
                    "`result-callbacks` of SCR207: `{name}` of `{key}` is not listed in `async-callbacks`, so it never matches"
                ));
            }
        }
    }
    Ok(Box::new(Options {
        async_callbacks,
        result_callbacks,
    }))
}

struct PerspectiveCallOffSessionThread;

/// A function that runs on a background thread, and why.
struct Background<'s> {
    /// The function passed to the background thread.
    callable: &'s Expr,
    /// What runs it: `system.util.invokeAsynchronous` or a helper path.
    runner: String,
    /// Whether what runs it gives its arguments itself: a parameter listed
    /// in `result-callbacks`.
    runner_gives_arguments: bool,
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
            if called_function(cx.ignition_version(), model, call)
                .is_some_and(|(p, _)| p == INVOKE_ASYNCHRONOUS)
                && let Some(callable) = argument(call, 0, "function")
            {
                background.push(Background {
                    callable,
                    runner: format!("`{INVOKE_ASYNCHRONOUS}`"),
                    runner_gives_arguments: false,
                });
            }
        });
        helper_callables(cx, unit, &mut background);

        // A function the background function calls runs on the same
        // thread: follow calls of functions of this script, once each.
        let unreachable: FxHashSet<TextRange> = model
            .unreachable_statements()
            .iter()
            .map(|(s, _)| s.range())
            .collect();
        // A function is followed once as a background function whose
        // runner gives its arguments and once as one other code calls: the
        // first skips fewer tests (`Body::calls`).
        let mut seen: FxHashSet<(TextRange, bool)> = FxHashSet::default();
        let mut reported: FxHashSet<TextRange> = FxHashSet::default();
        let mut found: Vec<(TextRange, String, TextRange)> = Vec::new();
        let mut work: Vec<(Body<'_>, &Background<'_>, bool)> = background
            .iter()
            .filter_map(|b| {
                Some((
                    resolve_callable(cx, unit, model, b.callable)?,
                    b,
                    b.runner_gives_arguments && only_passed_here(unit, model, b.callable),
                ))
            })
            .collect();
        work.reverse();
        let resolve = |e| resolve_callable(cx, unit, model, e);
        let library_session = if work.iter().any(|(_, _, given)| *given) {
            library_session_positions(cx, unit)
        } else {
            FxHashMap::default()
        };
        let reader = Reader {
            version: cx.ignition_version(),
            model,
            resolve: &resolve,
            library_session: &library_session,
            params: RefCell::default(),
        };
        while let Some((body, b, given)) = work.pop() {
            if !seen.insert((body.range(), given)) {
                continue;
            }
            let mut called = Vec::new();
            for call in body.calls(&reader, &unreachable, given) {
                if let Some(message) = problem(cx.ignition_version(), model, call, &b.runner) {
                    if reported.insert(call.range) {
                        found.push((call.range, message, b.callable.range()));
                    }
                } else if let Some(callee) = resolve(&call.func) {
                    called.push((callee, b, false));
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
        let Some((key, names)) = options
            .async_callbacks
            .get_key_value(&path)
            .or_else(|| options.async_callbacks.get_key_value(&u.dotted))
        else {
            continue;
        };
        let results = options.result_callbacks.get(key);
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
                    runner_gives_arguments: results.is_some_and(|l| l.contains(name)),
                });
            }
        }
    }
}

/// Whether nothing but this argument can call `callable`: a lambda, or a
/// name no other code of the script reads and other scripts cannot reach
/// (not a module-level function of a library module).
fn only_passed_here(unit: &ScriptUnit<'_, '_>, model: &SemanticModel<'_>, callable: &Expr) -> bool {
    let Expr::Name(n) = callable else {
        return matches!(callable, Expr::Lambda(_));
    };
    let Some(r) = model.reference_at(n.range) else {
        return false;
    };
    if r.resolution == Resolution::Global && unit.script.run_scope == RunScope::Library {
        return false;
    }
    let Some(id) = r.bindings.iter().next() else {
        return false;
    };
    !model
        .references()
        .any(|(_, other)| other.range != n.range && other.bindings.iter().any(|b| b == id))
}

/// The code a background function runs.
enum Body<'s> {
    Def(&'s [Stmt], &'s Arguments, TextRange),
    Lambda(&'s Expr, &'s Arguments, TextRange),
}

impl<'s> Body<'s> {
    fn range(&self) -> TextRange {
        match self {
            Body::Def(_, _, r) | Body::Lambda(_, _, r) => *r,
        }
    }

    fn visit(&self, v: &mut impl Visitor<'s>) {
        match self {
            Body::Def(body, ..) => body.iter().for_each(|s| v.visit_stmt(s)),
            Body::Lambda(e, ..) => v.visit_expr(e),
        }
    }

    /// The calls that run when the function is called, whatever it is
    /// given: not those after a statement that ends the code, nor those
    /// under a test of the function's own parameters.
    ///
    /// Which parameters count depends on who gives them. A function the
    /// background function calls gets its arguments from that code, which
    /// chooses the path: all its parameters count, and so they do for any
    /// background function by default. When what runs the function gives
    /// its required parameters itself (`given`: a `result-callbacks`
    /// function that nothing else calls), a call under a test of them
    /// fails whenever it runs: they count only when the function passes
    /// their value on as `sessionId`. A parameter with a default may keep
    /// it, and `*args` and `**kwargs` may be empty: they still count.
    fn calls(
        &self,
        reader: &Reader<'_, 's>,
        unreachable: &FxHashSet<TextRange>,
        given: bool,
    ) -> Vec<&'s ExprCall> {
        let args: &'s Arguments = match self {
            Body::Def(_, a, _) | Body::Lambda(_, a, _) => a,
        };
        let mut params = Vec::new();
        args.args.iter().for_each(|a| param_names(a, &mut params));
        params.extend(args.vararg.iter().chain(&args.kwarg).map(|n| n.as_str()));
        if given {
            let mut required = Vec::new();
            let without_default = args.args.len().saturating_sub(args.defaults.len());
            args.args
                .iter()
                .take(without_default)
                .for_each(|a| param_names(a, &mut required));
            if !required.is_empty() {
                let session = self.session_names(reader);
                params.retain(|p| !required.contains(p) || session.contains(p));
            }
        }
        let mut calls = Calls {
            out: Vec::new(),
            params: &params,
            unreachable,
        };
        match self {
            Body::Def(body, ..) => {
                calls.block(body);
            }
            Body::Lambda(e, ..) => calls.visit_expr(e),
        }
        calls.out
    }

    /// The names whose value reaches a `sessionId` argument in the
    /// function: read by the argument, or by what is assigned to such a
    /// name (also as a loop or comprehension variable).
    fn session_names(&self, reader: &Reader<'_, 's>) -> FxHashSet<&'s str> {
        let mut flow = SessionFlow {
            reader,
            names: FxHashSet::default(),
            assignments: Vec::new(),
        };
        self.visit(&mut flow);
        let mut names = flow.names;
        loop {
            let before = names.len();
            for (target, value) in &flow.assignments {
                if names.contains(target) {
                    names_read(value, &mut names);
                }
            }
            if names.len() == before {
                return names;
            }
        }
    }

    /// The parameters whose value reaches a `sessionId` argument, each with
    /// its position when it can be given positionally. Worked out once per
    /// function; a function met again while its own is being worked out
    /// (recursion) counts all its parameters.
    fn session_params(&self, reader: &Reader<'_, 's>) -> Rc<SessionParams<'s>> {
        let range = self.range();
        match reader.params.borrow().get(&range) {
            Some(Some(known)) => return known.clone(),
            Some(None) => return Rc::new(self.params_where(|_| true)),
            None => {}
        }
        reader.params.borrow_mut().insert(range, None);
        let session = self.session_names(reader);
        let known = Rc::new(self.params_where(|n| session.contains(n)));
        reader
            .params
            .borrow_mut()
            .insert(range, Some(known.clone()));
        known
    }

    /// The parameters, with their positions, that bind a name `pick` takes.
    fn params_where(&self, pick: impl Fn(&str) -> bool) -> SessionParams<'s> {
        let args: &'s Arguments = match self {
            Body::Def(_, a, _) | Body::Lambda(_, a, _) => a,
        };
        let session = |n: &str| pick(n);
        let mut out: Vec<(&'s str, Option<usize>)> = args
            .args
            .iter()
            .enumerate()
            .filter_map(|(i, a)| match a {
                Expr::Name(n) if session(&n.id) => Some((&*n.id, Some(i))),
                _ => None,
            })
            .collect();
        // A name inside a tuple parameter is only given positionally, as
        // part of its tuple: the whole argument counts.
        for (i, a) in args.args.iter().enumerate() {
            if let Expr::Tuple(_) = a {
                let mut names = Vec::new();
                param_names(a, &mut names);
                if names.iter().any(|n| session(n)) {
                    out.push(("", Some(i)));
                }
            }
        }
        out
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
        Expr::Lambda(l) => Body::Lambda(&l.body, &l.args, l.range),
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
                    Body::Def(&f.body, &f.args, f.range)
                }
                (BindingKind::Assignment, _, Some(Expr::Lambda(l))) if !b.unpacked => {
                    Body::Lambda(&l.body, &l.args, l.range)
                }
                _ => return None,
            }
        }
        _ => return None,
    };
    (!body.is_generator()).then_some(body)
}

/// The message for `call` when it needs the session it does not have.
fn problem(
    version: ignition_lint_stubs::IgnitionVersion,
    model: &SemanticModel<'_>,
    call: &ExprCall,
    runner: &str,
) -> Option<String> {
    let (path, function) = called_function(version, model, call)?;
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

/// The names a parameter (`a`, or a tuple `(a, b)`) binds.
fn param_names<'s>(param: &'s Expr, out: &mut Vec<&'s str>) {
    match param {
        Expr::Name(n) => out.push(&n.id),
        Expr::Tuple(t) => t.elts.iter().for_each(|e| param_names(e, out)),
        _ => {}
    }
}

/// Collects the calls a function body makes when it runs: not those in
/// nested functions, lambdas or generator expressions (decorators,
/// defaults and a generator expression's first iterable do run), nor
/// unreachable ones.
///
/// Nor those under a test that reads one of the function's parameters:
/// the caller chooses that path, as in a helper that passes `sessionId`
/// when it is given one and calls without it otherwise. After such an
/// `if` or `while` that may `return` or `raise`, the rest of the block is
/// skipped too.
struct Calls<'p, 's> {
    out: Vec<&'s ExprCall>,
    params: &'p [&'s str],
    /// The first statement of each unreachable run.
    unreachable: &'p FxHashSet<TextRange>,
}

impl<'s> Calls<'_, 's> {
    /// Visits a block; false when it may end the function on a path a
    /// parameter chooses, so that what follows it may not run.
    fn block(&mut self, body: &'s [Stmt]) -> bool {
        for stmt in body {
            if self.unreachable.contains(&stmt.range()) {
                break;
            }
            if !self.stmt(stmt) {
                return false;
            }
        }
        true
    }

    /// Visits `stmt`; false when the rest of its block may not run.
    fn stmt(&mut self, stmt: &'s Stmt) -> bool {
        match stmt {
            Stmt::If(StmtIf {
                test, body, orelse, ..
            })
            | Stmt::While(StmtWhile {
                test, body, orelse, ..
            }) => {
                self.visit_expr(test);
                if self.reads_param(test) {
                    return !exits(body) && !exits(orelse);
                }
                self.block(body) & self.block(orelse)
            }
            Stmt::For(s) => {
                self.visit_expr(&s.target);
                self.visit_expr(&s.iter);
                self.block(&s.body) & self.block(&s.orelse)
            }
            Stmt::With(s) => {
                self.visit_expr(&s.context_expr);
                if let Some(v) = &s.optional_vars {
                    self.visit_expr(v);
                }
                self.block(&s.body)
            }
            Stmt::TryExcept(s) => {
                let mut rest = self.block(&s.body);
                for h in &s.handlers {
                    h.type_
                        .iter()
                        .chain(&h.name)
                        .for_each(|e| self.visit_expr(e));
                    rest &= self.block(&h.body);
                }
                rest & self.block(&s.orelse)
            }
            Stmt::TryFinally(s) => self.block(&s.body) & self.block(&s.finalbody),
            Stmt::ClassDef(s) => {
                s.decorator_list
                    .iter()
                    .chain(&s.bases)
                    .for_each(|e| self.visit_expr(e));
                self.block(&s.body)
            }
            _ => {
                not_nested(self, stmt);
                true
            }
        }
    }

    fn reads_param(&self, expr: &'s Expr) -> bool {
        let mut reads = ReadsName(self.params, false);
        reads.visit_expr(expr);
        reads.1
    }
}

impl<'s> Visitor<'s> for Calls<'_, 's> {
    fn visit_stmt(&mut self, stmt: &'s Stmt) {
        self.stmt(stmt);
    }

    fn visit_expr(&mut self, expr: &'s Expr) {
        match expr {
            Expr::Call(c) => {
                self.out.push(c);
                walk_expr(self, expr);
            }
            // `a and f()`: the operands after one that reads a parameter
            // run only for some callers.
            Expr::BoolOp(b) => {
                for value in &b.values {
                    self.visit_expr(value);
                    if self.reads_param(value) {
                        break;
                    }
                }
            }
            Expr::IfExp(e) => {
                self.visit_expr(&e.test);
                if !self.reads_param(&e.test) {
                    self.visit_expr(&e.body);
                    self.visit_expr(&e.orelse);
                }
            }
            _ => not_nested_expr(self, expr),
        }
    }
}

/// Whether an expression reads one of the names.
struct ReadsName<'p, 's>(&'p [&'s str], bool);

impl<'s> Visitor<'s> for ReadsName<'_, 's> {
    fn visit_expr(&mut self, expr: &'s Expr) {
        if let Expr::Name(n) = expr
            && self.0.contains(&&*n.id)
        {
            self.1 = true;
        }
        not_nested_expr(self, expr);
    }
}

/// The names `expr` reads, added to `out`.
fn names_read<'s>(expr: &'s Expr, out: &mut FxHashSet<&'s str>) {
    struct Names<'o, 's>(&'o mut FxHashSet<&'s str>);
    impl<'s> Visitor<'s> for Names<'_, 's> {
        fn visit_expr(&mut self, expr: &'s Expr) {
            if let Expr::Name(n) = expr {
                self.0.insert(&n.id);
            }
            walk_expr(self, expr);
        }
    }
    Names(out).visit_expr(expr);
}

/// Parameters that a function passes on as `sessionId`, with their
/// positions.
type SessionParams<'s> = Vec<(&'s str, Option<usize>)>;

/// How to read the functions of a script: what `system.*` calls reach,
/// and which function of the script a called name runs.
struct Reader<'r, 's> {
    version: ignition_lint_stubs::IgnitionVersion,
    model: &'r SemanticModel<'s>,
    resolve: &'r dyn Fn(&'s Expr) -> Option<Body<'s>>,
    /// Calls of functions of other library modules: the positions of their
    /// parameters named `sessionId`.
    library_session: &'r FxHashMap<TextRange, Vec<usize>>,
    /// `Body::session_params` of each function, `None` while it is being
    /// worked out.
    params: RefCell<FxHashMap<TextRange, Option<Rc<SessionParams<'s>>>>>,
}

/// The calls in the script of functions of other library modules that
/// have a positional parameter named `sessionId`, with its positions.
fn library_session_positions(
    cx: &Checker<'_, '_>,
    unit: &ScriptUnit<'_, '_>,
) -> FxHashMap<TextRange, Vec<usize>> {
    let mut out = FxHashMap::default();
    let (Some(uses), Some((index, project))) = (library_uses(cx, unit), cx.project_index()) else {
        return out;
    };
    for u in uses {
        let Some(call) = u.call else { continue };
        if let LibraryLookup::Symbol {
            symbol, rest: 0, ..
        } = resolve_for_findings(index, project, &u.dotted)
            && let SymbolKind::Function(signature) = &symbol.kind
        {
            let positions: Vec<usize> = signature
                .params
                .iter()
                .take_while(|p| p.kind == ParameterKind::Positional)
                .enumerate()
                .filter(|(_, p)| p.name == "sessionId")
                .map(|(i, _)| i)
                .collect();
            if !positions.is_empty() {
                out.insert(call.range, positions);
            }
        }
    }
    out
}

/// Collects the names read by `sessionId` arguments and the assignments
/// to names, anywhere in a function. A `sessionId` argument is one passed
/// by keyword to any call, by position to a `system.perspective` function,
/// for a parameter of a function of the script that passes that parameter
/// on as `sessionId` itself, or for a parameter named `sessionId` of a
/// function of another library module; an unpacked `*args` or `**kwargs`
/// counts as one. It errs towards more names: each one only keeps a test
/// of a parameter from being reported.
struct SessionFlow<'f, 'r, 's> {
    reader: &'f Reader<'r, 's>,
    names: FxHashSet<&'s str>,
    /// Each name an assignment stores, with the value it assigns.
    assignments: Vec<(&'s str, &'s Expr)>,
}

impl<'s> SessionFlow<'_, '_, 's> {
    fn session_arguments(&self, call: &'s ExprCall) -> Vec<&'s Expr> {
        if let Some(k) = call.keywords.iter().find(|k| k.arg.as_str() == "sessionId") {
            return vec![&k.value];
        }
        if let Some((path, function)) =
            called_function(self.reader.version, self.reader.model, call)
        {
            let index = path.strip_prefix("system.perspective.").and_then(|_| {
                function
                    .variant(Scope::Gateway)?
                    .keyword_overload()?
                    .params
                    .iter()
                    .position(|p| p.name == Some("sessionId"))
            });
            return index.and_then(|i| call.args.get(i)).into_iter().collect();
        }
        if let Some(positions) = self.reader.library_session.get(&call.range) {
            return positions.iter().filter_map(|i| call.args.get(*i)).collect();
        }
        let Some(callee) = (self.reader.resolve)(&call.func) else {
            return Vec::new();
        };
        let params = callee.session_params(self.reader);
        let mut out = Vec::new();
        for &(name, position) in params.iter() {
            if let Some(k) = call
                .keywords
                .iter()
                .find(|k| !name.is_empty() && k.arg.as_str() == name)
            {
                out.push(&k.value);
            } else if let Some(a) = position.and_then(|i| call.args.get(i)) {
                out.push(a);
            }
        }
        out
    }

    fn assign(&mut self, target: &'s Expr, value: &'s Expr) {
        let mut targets = Vec::new();
        param_names(target, &mut targets);
        self.assignments
            .extend(targets.into_iter().map(|t| (t, value)));
    }
}

impl<'s> Visitor<'s> for SessionFlow<'_, '_, 's> {
    fn visit_stmt(&mut self, stmt: &'s Stmt) {
        match stmt {
            Stmt::Assign(a) => a.targets.iter().for_each(|t| self.assign(t, &a.value)),
            Stmt::For(f) => self.assign(&f.target, &f.iter),
            _ => {}
        }
        walk_stmt(self, stmt);
    }

    fn visit_expr(&mut self, expr: &'s Expr) {
        match expr {
            Expr::Call(call) => {
                for argument in self.session_arguments(call) {
                    names_read(argument, &mut self.names);
                }
                // An unpacked `*args` or `**kwargs` may carry `sessionId`.
                for unpacked in call.starargs.iter().chain(&call.kwargs) {
                    names_read(unpacked, &mut self.names);
                }
            }
            Expr::ListComp(ExprListComp { generators, .. })
            | Expr::SetComp(ExprSetComp { generators, .. })
            | Expr::DictComp(ExprDictComp { generators, .. })
            | Expr::GeneratorExp(ExprGeneratorExp { generators, .. }) => {
                generators
                    .iter()
                    .for_each(|g| self.assign(&g.target, &g.iter));
            }
            _ => {}
        }
        walk_expr(self, expr);
    }
}

/// Whether a block may `return` or `raise` (in its own code).
fn exits(body: &[Stmt]) -> bool {
    struct Exits(bool);
    impl<'s> Visitor<'s> for Exits {
        fn visit_stmt(&mut self, stmt: &'s Stmt) {
            match stmt {
                Stmt::Return(_) | Stmt::Raise(_) => self.0 = true,
                Stmt::FunctionDef(_) | Stmt::ClassDef(_) => {}
                _ => walk_stmt(self, stmt),
            }
        }

        fn visit_expr(&mut self, _: &'s Expr) {}
    }
    let mut v = Exits(false);
    body.iter().for_each(|s| v.visit_stmt(s));
    v.0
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
    fn helpers_that_branch_on_their_parameters() {
        let d = lint_module(
            RULE,
            "def notify(msg, sessionId\u{3d}None):\n    if sessionId is None:\n        system.perspective.sendMessage('a', {})\n    else:\n        system.perspective.sendMessage('a', {}, sessionId\u{3d}sessionId)\ndef early(sid\u{3d}None):\n    if sid:\n        system.perspective.navigate('/s', sessionId\u{3d}sid)\n        return\n    system.perspective.navigate('/b')\ndef nested(sid):\n    if X:\n        pass\n    elif sid:\n        raise ValueError()\n    system.perspective.refresh()\ndef short(sid):\n    sid or system.perspective.navigate('/c')\n    system.perspective.navigate('/d') if sid is None else None\ndef plain(path):\n    if not path:\n        path \u{3d} '/'\n    system.perspective.navigate(path)\ndef go(sid, flag):\n    def work():\n        notify('m', sid)\n        early(sid)\n        nested(sid)\n        short(sid)\n        plain(None)\n        if flag:\n            system.perspective.openPopup('i', 'V')\n    system.util.invokeAsynchronous(work)\n",
        );
        // A test of the helper's own parameter is the caller's choice; a
        // closure variable's (`flag`) is not.
        assert_eq!(
            flagged(&d),
            [
                "system.perspective.navigate(path)",
                "system.perspective.openPopup('i', 'V')",
            ]
        );
    }

    #[test]
    fn unreachable_calls_are_not_reported() {
        let d = lint_module(
            RULE,
            "def go():\n    def work():\n        system.perspective.navigate('/a')\n        return\n        system.perspective.navigate('/b')\n    system.util.invokeAsynchronous(work)\n    system.util.invokeAsynchronous(lambda: helper())\ndef helper():\n    raise ValueError()\n    system.perspective.refresh()\n",
        );
        assert_eq!(flagged(&d), ["system.perspective.navigate('/a')"]);
    }

    #[test]
    fn other_library_modules_and_star_imports() {
        // Functions of another library module are not followed.
        let f = with_library(
            library(
                "shop/util",
                "def notify():\n    system.perspective.navigate('/a')\n",
            ),
            "app/main",
            "def go():\n    def work():\n        shop.util.notify()\n    system.util.invokeAsynchronous(work)\n",
        );
        assert!(f.lint(&[RULE]).is_empty());
        // `from x import *` can rebind a module-level function.
        let f = with_library(
            library("shop/util", "def notify():\n    pass\n"),
            "app/main",
            "def work():\n    system.perspective.navigate('/a')\nfrom shop.util import *\ndef go():\n    system.util.invokeAsynchronous(work)\n",
        );
        assert!(f.lint(&[RULE]).is_empty());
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

    const RESULTS: &str = r#"async-callbacks = { "shop.ui.background.run" = ["work", "onDone"] }
result-callbacks = { "shop.ui.background.run" = ["onDone"] }"#;

    #[test]
    fn result_callbacks_that_test_what_they_are_given() {
        // Each callback is nested in `click`, as in a view event; the
        // option is about `onDone` only.
        let callbacks = [
            (
                "onDone",
                "guarded",
                "def guarded(result):\n    if result:\n        system.perspective.closePopup('a')\n",
            ),
            (
                "onDone",
                "early",
                "def early(result):\n    if not result:\n        return\n    system.perspective.closePopup('b')\n",
            ),
            (
                "onDone",
                "short",
                "def short(result):\n    result and system.perspective.closePopup('c')\n",
            ),
            (
                "onDone",
                "tupled",
                "def tupled((ok, extra)):\n    if ok:\n        system.perspective.closePopup('t')\n",
            ),
            (
                "onDone",
                "ternary",
                "def ternary(result):\n    system.perspective.closePopup('g') if result else None\n",
            ),
            (
                "onDone",
                "looping",
                "def looping(result):\n    while result:\n        system.perspective.closePopup('h')\n        result = None\n",
            ),
            (
                "onDone",
                "later",
                "later = lambda r: r and system.perspective.closePopup('f')\n",
            ),
            (
                "onDone",
                "both",
                "def both(result):\n    if result:\n        system.perspective.closePopup('d')\n",
            ),
            (
                "onDone",
                "callsBoth",
                "def callsBoth(result):\n    both(result)\n",
            ),
            (
                "onDone",
                "show",
                "def show(result):\n    if result is None:\n        system.perspective.closePopup('s')\n",
            ),
            (
                "onDone",
                "keyword",
                "def keyword(result, ctx):\n    if ctx:\n        system.perspective.navigate('/s', sessionId=ctx['sessionId'])\n    else:\n        system.perspective.navigate('/k')\n",
            ),
            (
                "onDone",
                "chain",
                "def chain(result, ctx):\n    if ctx:\n        a = ctx\n        sid = a['sessionId']\n        system.perspective.refresh(sessionId=sid)\n        return\n    system.perspective.refresh()\n",
            ),
            (
                "onDone",
                "positional",
                "def positional(result, ctx):\n    if not ctx:\n        system.perspective.print('p')\n    system.perspective.sendMessage('m', {}, 'session', ctx['sessionId'])\n",
            ),
            (
                "onDone",
                "throughHelper",
                "def throughHelper(result, sid):\n    if sid:\n        notify('x', sid)\n    else:\n        system.perspective.print('h')\n",
            ),
            (
                "onDone",
                "unpacked",
                "def unpacked(result, ctx):\n    if not ctx:\n        system.perspective.print('u')\n    system.perspective.navigate('/u', **ctx)\n",
            ),
            (
                "onDone",
                "looped",
                "def looped(result, sids):\n    if not sids:\n        system.perspective.print('l')\n    for s in sids:\n        system.perspective.print('l', sessionId=s)\n",
            ),
            (
                "onDone",
                "comprehension",
                "def comprehension(result, sids):\n    if not sids:\n        system.perspective.print('c')\n    [system.perspective.print('c', sessionId=s) for s in sids]\n",
            ),
            (
                "onDone",
                "optional",
                "def optional(result, verbose=False):\n    if verbose:\n        system.perspective.print('v')\n",
            ),
            (
                "onDone",
                "rest",
                "def rest(*results):\n    if results:\n        system.perspective.print('r')\n",
            ),
            (
                "onDone",
                "helped",
                "def helped(result):\n    helper(result)\n",
            ),
            (
                "onDone",
                "viaLibrary",
                "def viaLibrary(result, sid):\n    if sid:\n        shop.ui.notify.send('x', sid)\n    else:\n        system.perspective.print('o')\n",
            ),
            (
                "onDone",
                "deep",
                "def deep(result, sid):\n    if sid:\n        a1(sid)\n    else:\n        system.perspective.print('z')\n",
            ),
            (
                "onDone",
                "recursive",
                "def recursive(result, sid):\n    if sid:\n        r1(sid)\n    else:\n        system.perspective.print('q')\n",
            ),
            (
                "work",
                "passedThrough",
                "def passedThrough(mode):\n    if mode:\n        system.perspective.print('w')\n",
            ),
        ];
        let mut script = String::from(concat!(
            "def notify(msg, sessionId=None):\n    system.perspective.print(msg, sessionId=sessionId)\n",
            "def helper(result):\n    if result:\n        system.perspective.openPopup('i', 'V')\n",
            "def a1(s):\n    a2(s)\ndef a2(s):\n    a3(s)\ndef a3(s):\n    a4(s)\n",
            "def a4(s):\n    system.perspective.print('z', sessionId=s)\n",
            "def r1(s):\n    r2(s)\ndef r2(s):\n    r1(s)\n",
            "def click(self):\n",
        ));
        for (_, _, def) in callbacks {
            for line in def.lines() {
                script.push_str(&format!("    {line}\n"));
            }
        }
        for (parameter, name, _) in callbacks {
            script.push_str(&format!(
                "    shop.ui.background.run(self, {parameter}={name})\n"
            ));
        }
        script.push_str("    show(None)\n");
        script.push_str(
            "    shop.ui.background.run(self, lambda: 1, onDone=lambda r: r and system.perspective.closePopup('e'))\n",
        );
        let f = with_library(
            with_library(
                library("shop/ui/background", HELPER),
                "shop/ui/notify",
                "def send(msg, sessionId=None):\n    pass\n",
            ),
            "app/main",
            &script,
        );
        // Without `result-callbacks`, a test of a parameter is the
        // caller's choice, as everywhere.
        assert!(flagged(&f.lint_with(&[(RULE, OPTION)])).is_empty());
        // With it, the helper gives an `onDone`'s required parameters: a
        // test of one decides nothing about the session, unless the
        // callback passes its value on as `sessionId`. A parameter with a
        // default may keep it; a function the callback calls gets what the
        // callback chose; a callback the script also names (`both`,
        // `show`) may be called with other values; `work` is not listed.
        // The session is followed through a library function's parameter
        // named `sessionId`, a chain of script functions, and recursion.
        assert_eq!(
            flagged(&f.lint_with(&[(RULE, RESULTS)])),
            [
                "system.perspective.closePopup('a')",
                "system.perspective.closePopup('b')",
                "system.perspective.closePopup('c')",
                "system.perspective.closePopup('t')",
                "system.perspective.closePopup('g')",
                "system.perspective.closePopup('h')",
                "system.perspective.closePopup('f')",
                "system.perspective.closePopup('e')",
            ]
        );
    }

    #[test]
    fn result_callbacks_at_module_level_of_a_library() {
        // Another script may call a library module's function.
        let f = with_library(
            library("shop/ui/background", HELPER),
            "app/main",
            "def done(result):\n    if result:\n        system.perspective.closePopup('a')\ndef click(self):\n    shop.ui.background.run(self, onDone=done)\n",
        );
        assert!(flagged(&f.lint_with(&[(RULE, RESULTS)])).is_empty());
    }

    #[test]
    fn invoked_functions_test_what_their_caller_chose() {
        // `invokeAsynchronous` passes no arguments, or the `args` and
        // `kwargs` its caller chose: like a called function's, a test of
        // its parameters is the caller's choice.
        let d = lint_module(
            RULE,
            "def update(owner, background):\n    if not background:\n        system.perspective.sendMessage('A', {})\ndef kw(flag):\n    flag and system.perspective.refresh()\ndef work(flag=False):\n    if flag:\n        system.perspective.navigate('/w')\ndef go(owner):\n    update(owner, False)\n    system.util.invokeAsynchronous(update, [owner, True])\n    system.util.invokeAsynchronous(kw, kwargs={'flag': False})\n    system.util.invokeAsynchronous(work)\n    system.util.invokeAsynchronous(lambda r=None: r and system.perspective.print('x'))\n",
        );
        assert!(flagged(&d).is_empty());
    }

    #[test]
    fn helpers_reached_through_a_re_export() {
        // The option names the function where it is defined; scripts call
        // it through a module that imports it.
        let f = with_library(
            with_library(
                library("shop/ui/background", HELPER),
                "shop/ui/api",
                "from shop.ui.background import run\n",
            ),
            "app/main",
            "def click(self):\n    def work():\n        system.perspective.navigate('/a')\n    shop.ui.api.run(self, work)\n",
        );
        let d = f.lint_with(&[(RULE, OPTION)]);
        assert_eq!(flagged(&d), ["system.perspective.navigate('/a')"]);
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
            (
                "async-callbacks = { \"shop.run\" = [\"work\"] }\nresult-callbacks = { \"shop.run\" = [\"onDone\"] }",
                "`result-callbacks` of SCR207: `onDone` of `shop.run` is not listed in `async-callbacks`, so it never matches",
            ),
            (
                r#"result-callbacks = { "shop.run" = [] }"#,
                "`result-callbacks` of SCR207: `shop.run` lists no parameter names, so it never matches",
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
