"""Shared fixtures for CI integration tests.

The gateway base URL defaults to the docker-compose host port (8088) but can
be overridden with GATEWAY_URL for runs against a different stack.

The module's REST routes need the gateway's read permission. The CI overlay
restores docker/backups/gateway.gwbk, which holds a `ci` API token for that;
IGNITION_LINT_TOKEN overrides it for runs against another gateway.
"""

import os
import subprocess
import pytest
import requests

# The `ci` token in docker/backups/gateway.gwbk. It exists only on gateways
# restored from that backup (the CI overlay), never on a real one.
CI_TOKEN = "ci:hNp0KFKfqwHonTNH81BpqDxX82dzwcPoWG054AuKZGA"


@pytest.fixture(scope="session")
def gateway_url() -> str:
    return os.environ.get("GATEWAY_URL", "http://localhost:8088")


@pytest.fixture(scope="session")
def auth() -> tuple[str, str]:
    return (
        os.environ.get("GATEWAY_USER", "admin"),
        os.environ.get("GATEWAY_PASSWORD", "password"),
    )


@pytest.fixture(scope="session")
def gateway_session(auth) -> requests.Session:
    session = requests.Session()
    session.auth = auth
    return session


@pytest.fixture(scope="session")
def lint_api(gateway_url) -> "LintApi":
    return LintApi(gateway_url, os.environ.get("IGNITION_LINT_TOKEN", CI_TOKEN))


class LintApi:
    """GETs under /data/ignition-lint, with or without the API token."""

    def __init__(self, gateway_url: str, token: str):
        self.base = gateway_url.rstrip("/") + "/data/ignition-lint"
        self.token = token
        self.verify = os.environ.get("GATEWAY_INSECURE") != "1"

    def get(self, path: str, token: bool = True) -> requests.Response:
        headers = {"X-Ignition-API-Token": self.token} if token else {}
        return requests.get(
            self.base + path, headers=headers, timeout=120, verify=self.verify
        )


@pytest.fixture(scope="session")
def compose_files() -> list[str]:
    """Paths to the docker-compose files used by the workflow.

    COMPOSE_OVERLAY selects the lane overlay. This module ships for 8.3 only,
    so the default is docker-compose.ci-83.yaml.
    """
    here = os.path.dirname(os.path.abspath(__file__))
    repo_root = os.path.abspath(os.path.join(here, "..", ".."))
    overlay = os.environ.get("COMPOSE_OVERLAY", "docker-compose.ci-83.yaml")
    return [
        os.path.join(repo_root, "docker", "docker-compose.yaml"),
        os.path.join(repo_root, "docker", overlay),
    ]


@pytest.fixture(scope="session")
def gateway_logs(compose_files) -> str:
    """Captured gateway container logs at test session start.

    Returns "" if the container is not reachable (e.g., running tests
    without docker).
    """
    cmd = ["docker", "compose"]
    for path in compose_files:
        cmd.extend(["-f", path])
    cmd.extend(["logs", "--no-color", "--no-log-prefix", "gateway"])
    try:
        result = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
        return result.stdout + result.stderr
    except (FileNotFoundError, subprocess.TimeoutExpired):
        return ""
