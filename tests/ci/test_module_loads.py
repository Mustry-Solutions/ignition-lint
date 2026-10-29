"""Sanity checks that Ignition Lint loaded on the CI gateway."""

import pytest

PLATFORM_STARTUP_FRAGMENT = "Starting up module 'dev.bwdesigngroup.lint.IgnitionLint'"
HOOK_STARTUP_FRAGMENT = "Ignition Lint gateway hook started"
LINTER_UNAVAILABLE_FRAGMENT = "The linter is not available on this gateway"


def test_platform_logged_module_startup(gateway_logs):
    if not gateway_logs:
        pytest.skip("docker compose logs unavailable")
    assert PLATFORM_STARTUP_FRAGMENT in gateway_logs, (
        f"platform never logged module start — modl may be quarantined.\n"
        f"Tail of gateway logs:\n{gateway_logs[-2000:]}"
    )


def test_hook_logged_its_startup(gateway_logs):
    if not gateway_logs:
        pytest.skip("docker compose logs unavailable")
    assert HOOK_STARTUP_FRAGMENT in gateway_logs, (
        f"gateway hook never finished startup.\n"
        f"Tail of gateway logs:\n{gateway_logs[-2000:]}"
    )


def test_bundled_linter_installed(gateway_logs):
    if not gateway_logs:
        pytest.skip("docker compose logs unavailable")
    assert LINTER_UNAVAILABLE_FRAGMENT not in gateway_logs
