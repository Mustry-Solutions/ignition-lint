"""Generate version-specific overrides of the shared 8.3.3 lint tables."""
import json
from pathlib import Path
import sys

import codegen
import normalize


def contract(kind, entry):
    # 8.1 lacks Designer hints. Differences in parameter documentation and
    # return types do not change a call's validity. Keep Java array markers
    # because Jython permits a variable argument count for those overloads.
    if kind == "functions":
        return {scope: (v["deprecated"], v["replacement"], [
            (o["kind"], o.get("varargs"), o.get("varkw"),
             [(p["name"] if o["kind"] != "positional" else None,
               p["required"], (p["type"] or "").endswith("[]")) for p in o["params"]])
            for o in v["overloads"]]) for v in entry["variants"] for scope in v["scopes"]}
    if kind == "objects":
        return {scope: v["kind"] for v in entry["variants"] for scope in v["scopes"]}
    return entry


def system_tables(system, original):
    for scope, regs in system["registrations"].items():
        if not regs or any(not r.get("ok") for r in regs):
            raise ValueError(f"Incomplete {scope} registration")
    tables = {}
    members = {}
    for kind, variant in [("functions", "Function"), ("packages", "Package"),
                          ("objects", "Object"), ("constants", "Constant")]:
        before = {x["path"]: contract(kind, x) for x in original[kind]}
        changed = tables[kind] = []
        for x in system[kind]:
            path = x["path"]
            if before.pop(path, None) != contract(kind, x):
                members[path] = "Some(Member::%s(&%s[%d]))" % (variant, kind.upper(), len(changed))
                changed.append(x)
        for path in before:
            members.setdefault(path, "None")
    out = []
    codegen.gen_system(tables, out)
    out.append("pub(super) static MEMBERS: &[(&str, Option<Member>)] = &[")
    for path in sorted(members):
        out.append("    (%s, %s)," % (codegen.rs_str(path), members[path]))
    out.append("];")
    return "\n".join(out)


def signatures(data):
    gateway = {f["name"].lower(): f["arity"] for f in data["functions"]}
    view = dict(gateway)
    view.update({f["name"].lower(): f["arity"]
                 for f in data["contexts"]["perspective"]["functions"]})
    return gateway, view


def component_tables(perspective, reference):
    # View parsing binds extension script arguments before rules run.
    # Its shared parser is valid only while these declarations agree.
    def extensions(data):
        return {c["id"]: c["extension_functions"] for c in data["components"]
                if c["extension_functions"]}

    if extensions(perspective) != extensions(reference):
        raise ValueError("Component extension functions differ from the shared parser")
    before = {c["id"]: c for c in reference["components"]}
    changed = [c for c in perspective["components"] if before.pop(c["id"], None) != c]
    shared = dict(perspective["shared_schemas"])
    for name, schema in reference["shared_schemas"].items():
        if shared.pop(name, None) != schema:
            raise ValueError(f"Shared schema {name} differs from the base")
    out = []
    codegen.gen_perspective({"components": changed, "shared_schemas": shared}, out)
    out.append("pub(super) static REMOVED: &[&str] = %s;" % codegen.rs_strs(sorted(before)))
    return "\n".join(out)


def reuse_tables(src, line, members, components):
    # A patch can change just one table, or neither. Re-export byte-identical
    # tables from the earliest matching patch. Only committed Rust sources are
    # needed to regenerate one target in CI. Never follow chains of aliases.
    family, _, patch = line.rpartition(".")
    if family not in ("8.1", "8.3"):
        return members, components
    prefix = family.replace(".", "")
    candidates = {}
    for path in src.glob(f"generated_{prefix}*.rs"):
        suffix = path.stem[len("generated_" + prefix):]
        if family == "8.1" and not suffix:
            suffix = "48"  # generated_81.rs is the first 8.1 reference.
        if suffix.isdigit() and int(suffix) < int(patch):
            candidates[int(suffix)] = path
    reused_members = reused_components = None
    for _, path in sorted(candidates.items()):
        module = path.stem[len("generated_"):]
        earlier = path.read_text()
        if not reused_members and members in earlier:
            reused_members = f"pub(super) use super::v{module}::MEMBERS;"
        if not reused_components and components in earlier:
            reused_components = f"pub(super) use super::v{module}::{{COMPONENT_TYPES, REMOVED}};"
    return reused_members or members, reused_components or components


def generate(raw, crate, line, expected):
    def base(name):
        return json.loads((crate / "data" / (name + ".json")).read_text())

    system = normalize.build_system(raw)
    build = system["build"]
    normalize.validate_build(raw, build, expected)

    # Stop on new expression signatures or built-ins before silently applying
    # the shared tables to a version with different behaviour.
    if signatures(normalize.build_expression(raw)) != signatures(base("expression")):
        raise ValueError("Expression functions or arities differ from the shared tables")
    if normalize.build_builtins(raw)["builtins"] != base("builtins")["builtins"]:
        raise ValueError("Jython built-ins differ from the shared tables")

    members = system_tables(system, base("system"))
    components = component_tables(normalize.build_perspective(raw), base("perspective"))
    src = crate / "src"
    members, components = reuse_tables(src, line, members, components)
    out = [f"// @generated by stubs-gen/version_tables.py from {build}. Do not edit."]
    if not all(t.startswith("pub(super) use ") for t in (members, components)):
        out.append("use crate::*;")
    out.extend(["", members, components])
    path = src / ("generated_" + line.replace(".", "") + ".rs")
    text = "\n".join(out) + "\n"
    if not path.exists() or path.read_text() != text:
        path.write_text(text)


if __name__ == "__main__":
    generate(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3], sys.argv[4])
