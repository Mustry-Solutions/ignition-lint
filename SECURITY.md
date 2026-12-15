# Security policy

## Supported versions

Only the latest release gets security fixes. Older releases, including those
published as `iglint`, do not. The latest release is listed on the
[releases page](https://github.com/Mustry-Solutions/ignition-lint/releases/latest).

## Reporting a vulnerability

Do not open a public issue. Report it privately through GitHub:
[report a vulnerability](https://github.com/Mustry-Solutions/ignition-lint/security/advisories/new).

Examples of what to report: a project file that makes ignition-lint run code,
read or write files outside the project, or leak data; a problem in the
Ignition module that affects the gateway; a problem with the release
signatures or artifacts.

Please include:

* the ignition-lint version (`ignition-lint --version`) and how you ran it
  (command line, VS Code extension, language server, Ignition module);
* the steps to reproduce it, with a small, hand-written example project if
  one is needed (no customer data);
* what an attacker can do with it.

## What to expect

We aim to acknowledge your report within a few working days. We will keep
you informed while we look into it, and agree with you on when to publish
the fix and the advisory. We credit reporters in the advisory unless you
prefer not to be named.
