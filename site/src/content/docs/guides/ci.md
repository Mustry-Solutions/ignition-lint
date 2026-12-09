---
title: CI integration
description: Run ignition-lint in GitHub Actions, GitLab CI, Azure Pipelines and other CI systems, with annotations, SARIF code scanning and Code Quality reports.
---

ignition-lint is a single binary with a clear exit status, so any CI system can run it. What differs is how findings are shown: as annotations on the pull request, in a code scanning dashboard, or in a test report. Pick the matching `--output-format` (all formats are described in [Output formats](/reference/output-formats/)).

## The gate

```sh
ignition-lint check
```

- Exit status `0`: no finding at or above the `--error-on` level (default `warning`).
- Exit status `1`: at least one such finding.
- Exit status `2`: usage, configuration or internal error.

Useful variations:

| Option | Effect |
|---|---|
| `--error-on error` (or `--ignore-warnings`) | only errors fail the build |
| `--error-on info` | every finding fails the build |
| `--exit-zero` | never fail on findings (for a report-only job) |
| `-o FILE` / `--output-file FILE` | write the report to a file instead of standard output |
| `-q` / `--quiet` | findings only, no summary |
| `--no-cache` | do not read or write `.ignition_lint_cache` (see [caching in CI](#caching-in-ci)) |

On an existing project, commit a [baseline](/guides/baseline/) first so that only new findings fail.

## Installing ignition-lint in the job

Replace `vX.Y.Z` below with a tag that provides the renamed archives. The examples download a Linux x86_64 binary from [GitHub releases](https://github.com/Mustry-Solutions/ignition-lint/releases) (it is statically linked and runs on any Linux image) and put it on the `PATH`. The archive `ignition-lint-linux-x64.tar.gz` holds a directory of the same name with the `ignition-lint` binary. Change the version in one place to upgrade. The release's `SHA256SUMS` file holds the checksum of every archive, which the GitHub Actions example checks; for a stronger check, compare against a hash you recorded yourself.

Once the renamed package is published to PyPI, an image with Python can install it with `pip install ignition-lint==X.Y.Z`.

## GitHub Actions

Annotations on the changed lines of a pull request, plus code scanning alerts:

```yaml
# .github/workflows/ignition-lint.yml
name: ignition-lint
on: [pull_request, push]

jobs:
  ignition-lint:
    runs-on: ubuntu-latest
    permissions:
      contents: read
      security-events: write   # only for the SARIF upload
    steps:
      - uses: actions/checkout@v4
      - name: Install ignition-lint
        env:
          IGNITION_LINT_VERSION: vX.Y.Z
        run: |
          cd "$RUNNER_TEMP"
          url="https://github.com/Mustry-Solutions/ignition-lint/releases/download/${IGNITION_LINT_VERSION}"
          curl -sSfLO "$url/ignition-lint-linux-x64.tar.gz"
          curl -sSfLO "$url/SHA256SUMS"
          sha256sum -c --ignore-missing SHA256SUMS
          tar -xzf ignition-lint-linux-x64.tar.gz
          echo "$RUNNER_TEMP/ignition-lint-linux-x64" >> "$GITHUB_PATH"
      # Annotations, and the gate.
      - run: ignition-lint check --output-format github
      # Code scanning (optional): a SARIF report, uploaded even when the gate failed.
      - run: ignition-lint check --output-format sarif --output-file ignition-lint.sarif --exit-zero
        if: always()
      - uses: github/codeql-action/upload-sarif@v3
        if: always()
        with:
          sarif_file: ignition-lint.sarif
```

The `github` format prints workflow commands, which GitHub turns into annotations:

```text
::error file=projects/demo-hmi/com.inductiveautomation.perspective/views/Line/Overview/view.json,line=84,col=75,endLine=84,endColumn=94,title=REF001::View `Line/PumpDetial` does not exist
::warning file=projects/demo-hmi/com.inductiveautomation.perspective/views/Line/Overview/view.json,line=56,col=43,endLine=56,endColumn=46,title=BIND004::`now` polls every 1000 ms, faster than the minimum of 10000 ms
```

Errors become `::error`, warnings `::warning` and info findings `::notice`.

## GitLab CI

GitLab shows Code Quality reports in merge requests:

```yaml
# .gitlab-ci.yml
ignition-lint:
  image: python:3.12   # any Linux image with curl
  variables:
    IGNITION_LINT_VERSION: vX.Y.Z
  script:
    - curl -sSfL -o /tmp/ignition-lint.tar.gz "https://github.com/Mustry-Solutions/ignition-lint/releases/download/${IGNITION_LINT_VERSION}/ignition-lint-linux-x64.tar.gz"
    - tar -xzf /tmp/ignition-lint.tar.gz -C /usr/local/bin --strip-components=1 ignition-lint-linux-x64/ignition-lint
    - ignition-lint check --output-format gitlab --output-file gl-code-quality-report.json
  artifacts:
    when: always
    reports:
      codequality: gl-code-quality-report.json
```

## Azure DevOps Pipelines

The `azure` format prints `##vso[task.logissue]` logging commands, which show up as errors and warnings in the build summary:

```yaml
# azure-pipelines.yml
pool:
  vmImage: ubuntu-latest
variables:
  IGNITION_LINT_VERSION: vX.Y.Z
steps:
  - script: |
      curl -sSfL "https://github.com/Mustry-Solutions/ignition-lint/releases/download/$(IGNITION_LINT_VERSION)/ignition-lint-linux-x64.tar.gz" \
        | tar -xz -C "$(Agent.TempDirectory)"
      echo "##vso[task.prependpath]$(Agent.TempDirectory)/ignition-lint-linux-x64"
    displayName: Install ignition-lint
  - script: ignition-lint check --output-format azure
    displayName: ignition-lint
```

```text
##vso[task.logissue type=error;sourcepath=projects/demo-hmi/com.inductiveautomation.perspective/views/Line/Overview/view.json;linenumber=84;columnnumber=75;code=REF001]View `Line/PumpDetial` does not exist
```

To also publish the findings as test results, add a JUnit report:

```yaml
  - script: ignition-lint check --output-format junit --output-file ignition-lint-junit.xml --exit-zero
    displayName: ignition-lint (JUnit report)
    condition: always()
  - task: PublishTestResults@2
    condition: always()
    inputs:
      testResultsFormat: JUnit
      testResultsFiles: ignition-lint-junit.xml
```

## Other CI systems

- **JUnit XML** (`--output-format junit`) works with Jenkins, TeamCity, Bitbucket Pipelines, CircleCI and most others: one test case per finding, grouped by file.
- **SARIF** (`--output-format sarif`) is read by many code scanning and review tools.
- **JSON** and **JSON lines** (`json`, `json-lines`) are for your own scripts and dashboards.

## Caching in CI

ignition-lint caches results in `.ignition_lint_cache` in the project root. In CI a cold run is already fast (about 0.16 s on a 500-view synthetic corpus, 0.6 s on 2 CPUs), so caching across jobs is rarely worth it. Either keep the directory between runs with your CI's cache feature, or pass `--no-cache` to avoid writing it.

## Running only on changed files

ignition-lint can lint a list of files (`ignition-lint check path/a.py path/b/view.json`), and still analyses the whole workspace around them, so cross-resource rules see the full project. For pull request gates, linting everything is usually simpler and still fast; per-file runs are what the [pre-commit hook](/guides/pre-commit/) does.
