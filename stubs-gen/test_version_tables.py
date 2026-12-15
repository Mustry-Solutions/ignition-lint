"""Offline checks for patch generation. Run python3 -m unittest discover -s stubs-gen."""
from pathlib import Path
import tempfile
import unittest

import normalize
import version_tables as tables


def system(*packages):
    return {
        "packages": [{"path": p, "scopes": ["gateway"]} for p in packages],
        "functions": [], "objects": [], "constants": [],
        "registrations": {"designer": [{"ok": True}], "client": [{"ok": True}]},
    }


class VersionTablesTest(unittest.TestCase):
    def test_wrong_version_and_mixed_builds(self):
        with tempfile.TemporaryDirectory() as directory:
            raw = Path(directory)
            (raw / "expression.json").write_text('{"ignition_version": "8.3.7 (b1)"}')
            (raw / "perspective.json").write_text('{"ignition_version": "8.3.7 (b2)"}')
            with self.assertRaisesRegex(ValueError, "Expected 8.3.7"):
                normalize.validate_build(raw, "8.3.70 (b1)", "8.3.7")
            with self.assertRaisesRegex(ValueError, "perspective.json"):
                normalize.validate_build(raw, "8.3.7 (b1)", "8.3.7")

            (raw / "perspective.json").write_text('{"ignition_version": "8.3.7 (b1)"}')
            for payload in ('{}', '{"ignition_version": "8.3.6 (b1)"}'):
                (raw / "scopes.json").write_text(payload)
                with self.assertRaisesRegex(ValueError, "scopes.json"):
                    normalize.validate_build(raw, "8.3.7 (b1)", "8.3.7")

    def test_removal_addition_and_inheritance(self):
        old = system("system.old", "system.same")
        new = system("system.added", "system.same")
        result = tables.system_tables(new, old)
        self.assertIn('("system.old", None)', result)
        self.assertIn('("system.added", Some(Member::Package(&PACKAGES[0])))', result)
        self.assertNotIn("system.same", result)
        self.assertLess(result.index('("system.added"'), result.index('("system.old"'))

    def test_changed_call_contract(self):
        def signature(name, kind="keyword", ty="str"):
            param = {"name": name, "required": False, "type": ty}
            overload = {"kind": kind, "params": [param]}
            variant = {"scopes": ["gateway"], "deprecated": False,
                       "replacement": None, "overloads": [overload]}
            return tables.contract("functions", {"variants": [variant]})

        self.assertNotEqual(signature("a"), signature("b"))
        self.assertEqual(signature("a", "positional"), signature(None, "positional"))
        self.assertNotEqual(signature("a"), signature("a", ty="str[]"))

    def test_incomplete_registration_cannot_remove_a_whole_scope(self):
        for registrations in ([], [{"ok": False}]):
            new = system()
            new["registrations"]["client"] = registrations
            with self.assertRaisesRegex(ValueError, "client"):
                tables.system_tables(new, system("system.tag"))

    def test_reuse_is_per_table_and_only_from_earlier_patches(self):
        with tempfile.TemporaryDirectory() as directory:
            src = Path(directory)
            (src / "generated_836.rs").write_text("members 6\ncomponents 6\n")
            (src / "generated_837.rs").write_text("members 6\ncomponents 7\n")
            (src / "generated_8310.rs").write_text("members 10\ncomponents 10\n")
            members, components = tables.reuse_tables(src, "8.3.8", "members 6", "components 7")
            self.assertEqual(members, "pub(super) use super::v836::MEMBERS;")
            self.assertEqual(components, "pub(super) use super::v837::{COMPONENT_TYPES, REMOVED};")
            for version in ("8.3.8", "8.3.10", "8.1.50", "2027"):
                self.assertEqual(tables.reuse_tables(src, version, "members 10", "components 10"),
                                 ("members 10", "components 10"))

    def test_later_81_releases_reuse_the_first_snapshot(self):
        with tempfile.TemporaryDirectory() as directory:
            src = Path(directory)
            (src / "generated_81.rs").write_text("members 48\ncomponents 48\n")
            members, components = tables.reuse_tables(src, "8.1.49", "members 48", "components 49")
            self.assertEqual(members, "pub(super) use super::v81::MEMBERS;")
            self.assertEqual(components, "components 49")

    def test_perspective_expression_overrides_are_compared(self):
        def signatures(count):
            return tables.signatures({
                "functions": [{"name": "example", "arity": None}],
                "contexts": {"perspective": {"functions": [
                    {"name": "Example", "arity": {"min": count}}
                ]}},
            })

        self.assertEqual(signatures(1)[0], signatures(2)[0])
        self.assertNotEqual(signatures(1)[1], signatures(2)[1])

    def test_new_extension_arguments_require_parser_support(self):
        def schema(params):
            return {"components": [{"id": "ia.example", "extension_functions": [
                {"name": "format", "params": params}
            ]}]}

        with self.assertRaisesRegex(ValueError, "extension functions"):
            tables.component_tables(schema(["value", "key"]), schema(["value"]))
