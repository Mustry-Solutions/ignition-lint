"""Contract tests for the REST routes under /data/ignition-lint.

Scripts and CI read these routes, so the response shapes are pinned here:
GET /status and GET /projects/:project/findings, the token requirement, and
the findings of the LintDemo example project (mounted from examples/projects).
The LintDemo table is the bundled linter's answer for that project, so a
linter upgrade that changes it fails here and gets a deliberate update.

Not covered: the Designer RPC (lint of unsaved text, fixes), which has no
REST surface; it is covered by the JUnit tests of the gateway and designer
subprojects.
"""

import time

import pytest

PROJECT = "LintDemo"
OVERVIEW = "projects/LintDemo/com.inductiveautomation.perspective/views/Inventory/Overview/view.json"
LIBRARY = "projects/LintDemo/ignition/script-python/inventory/code.py"
STARTUP = "projects/LintDemo/ignition/startup/onStartup.py"

# (code, severity, file, line, node path, fix applicability or None)
LINTDEMO_FINDINGS = {
    ("VIEW015", "warning", OVERVIEW, 3, "view.custom.unusedFlag", "safe"),
    ("BIND004", "warning", OVERVIEW, 34, "root/Clock.props.text@binding", None),
    ("BIND009", "error", OVERVIEW, 61, "root/Total.props.text@binding.transforms[0]", None),
    ("SCR103", "warning", OVERVIEW, 88, "root/Details@events.component.onActionPerformed", "unsafe"),
    ("REF001", "error", OVERVIEW, 88, "root/Details@events.component.onActionPerformed", None),
    ("A11Y001", "warning", OVERVIEW, 97, "root/Logo", None),
    ("SCR102", "warning", LIBRARY, 5, "inventory", "safe"),
    ("SCR101", "error", LIBRARY, 15, "inventory", None),
    ("SCR106", "warning", LIBRARY, 16, "inventory", None),
    ("SCR204", "warning", LIBRARY, 21, "inventory", None),
    ("SCR110", "warning", LIBRARY, 25, "inventory", "unsafe"),
    ("SCR103", "warning", STARTUP, 3, "startup", "unsafe"),
}

STATUS_KEYS = {"available", "version", "platform", "moduleVersion"}
RESULT_KEYS = {"project", "revision", "checkedAt", "durationMs", "findings"}
FINDING_KEYS = {
    "code",
    "name",
    "severity",
    "message",
    "file",
    "project",
    "moduleId",
    "typeId",
    "resourcePath",
    "dataKey",
    "line",
    "column",
    "endLine",
    "endColumn",
    "offset",
    "length",
    "nodePath",
    "fingerprint",
}


@pytest.fixture(scope="module")
def demo(lint_api):
    """The LintDemo findings, waiting out the first lint after startup."""
    deadline = time.time() + 120
    while True:
        response = lint_api.get("/projects/%s/findings" % PROJECT)
        if response.status_code == 200 or time.time() > deadline:
            return response
        time.sleep(5)


def test_status_reports_the_bundled_linter(lint_api):
    response = lint_api.get("/status")

    assert response.status_code == 200
    body = response.json()
    assert set(body) == STATUS_KEYS
    assert body["available"] is True
    # The bundled linter's name: ignition-lint, or iglint for releases up to 0.1.0.
    assert body["version"].startswith(("ignition-lint ", "iglint "))
    assert body["platform"] == "linux-x64"


def test_routes_refuse_requests_without_a_token(lint_api):
    assert lint_api.get("/status", token=False).status_code == 401
    assert lint_api.get("/projects/%s/findings" % PROJECT, token=False).status_code == 401


def test_unknown_project_is_not_found(lint_api):
    response = lint_api.get("/projects/Nope/findings")

    assert response.status_code == 404
    body = response.json()
    assert body["error"] == "project Nope does not exist on this gateway"
    assert body["findings"] == []
    assert body["revision"] == 0


def test_project_findings_shape(demo):
    assert demo.status_code == 200
    body = demo.json()
    assert RESULT_KEYS <= set(body)
    assert "error" not in body
    assert body["project"] == PROJECT
    assert body["revision"] >= 1
    for finding in body["findings"]:
        assert FINDING_KEYS <= set(finding), finding["code"]
        assert finding["project"] == PROJECT


def test_lintdemo_findings(demo):
    found = {
        (
            f["code"],
            f["severity"],
            f["file"],
            f["line"],
            f["nodePath"],
            (f.get("fix") or {}).get("applicability"),
        )
        for f in demo.json()["findings"]
    }

    assert found == LINTDEMO_FINDINGS


def test_fixes_carry_a_message(demo):
    fixes = [f["fix"] for f in demo.json()["findings"] if f.get("fix")]

    assert fixes
    for fix in fixes:
        assert fix["applicability"] in ("safe", "unsafe", "display-only")
        assert fix["message"]


def test_findings_in_view_scripts_carry_the_script(demo):
    findings = [f for f in demo.json()["findings"] if "@" in f["nodePath"]]

    assert findings
    for f in findings:
        embedded = f["embedded"]
        assert set(embedded) == {"text", "offset", "length"}
        assert 0 <= embedded["offset"] <= len(embedded["text"])


def test_an_unchanged_project_keeps_its_revision(lint_api, demo):
    again = lint_api.get("/projects/%s/findings" % PROJECT)

    assert again.status_code == 200
    assert again.json()["revision"] == demo.json()["revision"]
