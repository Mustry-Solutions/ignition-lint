"""Write an 8.3 API token for the contract tests into a gateway config folder.

    python tests/ci/provision_token.py <config-dir> <token-file>

<config-dir> is a copy of the gateway's data/config (or an empty folder for a
gateway that has not booted yet). Three resources are written under
resources/core/ignition/, the recipe test-framework's `ignition-test provision`
uses:

1. security-levels: a custom level, "Ignition Lint CI";
2. security-properties: that level added to the gateway's read permissions
   (the module's REST routes require PermissionType.READ);
3. api-token/ci: a basic-token profile granting the level, with
   tokenHash = base64url(sha256(base64url_decode(secret))).

The header value (`ci:<secret>`) goes to <token-file>. Copy the folder back
into the gateway and restart it; tokens are read at startup.
"""

import base64
import hashlib
import json
import os
import secrets
import sys
import uuid

LEVEL = {"name": "Ignition Lint CI", "children": []}
TOKEN_NAME = "ci"


def b64url(raw):
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")


def b64url_decode(text):
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def read_json(path, default):
    if os.path.exists(path):
        with open(path) as fh:
            text = fh.read().strip()
        if text:
            return json.loads(text)
    return default


def write_resource(folder, config):
    os.makedirs(folder, exist_ok=True)
    with open(os.path.join(folder, "config.json"), "w") as fh:
        json.dump(config, fh, indent=2)
    meta = os.path.join(folder, "resource.json")
    if not os.path.exists(meta):
        with open(meta, "w") as fh:
            json.dump(
                {
                    "scope": "A",
                    "version": 1,
                    "restricted": False,
                    "overridable": True,
                    "files": ["config.json"],
                    "attributes": {"uuid": str(uuid.uuid4()), "enabled": True},
                },
                fh,
                indent=2,
            )


def has_level(levels):
    return any(level.get("name") == LEVEL["name"] for level in levels)


def provision(config_dir):
    ignition = os.path.join(config_dir, "resources", "core", "ignition")

    levels_dir = os.path.join(ignition, "security-levels")
    levels = read_json(os.path.join(levels_dir, "config.json"), {"securityLevels": []})
    levels.setdefault("securityLevels", [])
    if not has_level(levels["securityLevels"]):
        levels["securityLevels"].append(dict(LEVEL))
    write_resource(levels_dir, levels)

    props_dir = os.path.join(ignition, "security-properties")
    props = read_json(os.path.join(props_dir, "config.json"), {})
    read = props.get("readPermissions") or {"securityLevels": [], "type": "AnyOf"}
    read.setdefault("securityLevels", [])
    if not has_level(read["securityLevels"]):
        read["securityLevels"].append(dict(LEVEL))
    read["type"] = "AnyOf"
    props["readPermissions"] = read
    write_resource(props_dir, props)

    secret = b64url(secrets.token_bytes(32))
    token_hash = b64url(hashlib.sha256(b64url_decode(secret)).digest())
    write_resource(
        os.path.join(ignition, "api-token", TOKEN_NAME),
        {
            "profile": {
                "type": "basic-token",
                "secureChannelRequired": False,
                "securityLevels": [{"name": "Authenticated", "children": []}, dict(LEVEL)],
                "timestamp": 0,
            },
            "settings": {"tokenHash": token_hash},
        },
    )
    return "%s:%s" % (TOKEN_NAME, secret)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    token = provision(sys.argv[1])
    with open(sys.argv[2], "w") as fh:
        fh.write(token)
