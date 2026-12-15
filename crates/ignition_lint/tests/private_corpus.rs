//! Runs every rule on the private corpus named by `IGNITION_LINT_PRIVATE_CORPUS`
//! and prints aggregates only (file count, findings per rule, time).
//!
//! `IGNITION_LINT_PRIVATE_CORPUS=<path> cargo test --release -p ignition-lint --test private_corpus -- --ignored --nocapture`

use std::collections::BTreeMap;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Instant;

use ignition_lint_linter::engine::{CheckOptions, check};
use ignition_lint_linter::rules::ALL;
use ignition_lint_linter::settings::{LinterSettings, ProjectSettings, RuleSettings};
use ignition_lint_linter::{RuleCode, RuleMeta};

#[test]
#[ignore = "needs IGNITION_LINT_PRIVATE_CORPUS"]
fn all_rules_on_private_corpus() {
    let Some(root) = std::env::var_os("IGNITION_LINT_PRIVATE_CORPUS").map(PathBuf::from) else {
        eprintln!("IGNITION_LINT_PRIVATE_CORPUS is not set");
        return;
    };
    let rules = ALL
        .iter()
        .map(|meta: &&'static RuleMeta| {
            (
                RuleCode::new(meta),
                RuleSettings {
                    severity: meta.default_severity,
                    options: BTreeMap::new(),
                },
            )
        })
        .collect();
    let settings = ProjectSettings {
        root: root.clone(),
        base: Arc::new(LinterSettings {
            rules,
            strict: false,
            ignition_version: Default::default(),
        }),
        ..ProjectSettings::default()
    };
    let start = Instant::now();
    let result = check(&settings, &[root], &CheckOptions::default());
    let elapsed = start.elapsed();
    let mut counts: BTreeMap<&str, usize> = BTreeMap::new();
    for d in &result.diagnostics {
        *counts.entry(d.rule.code()).or_default() += 1;
    }
    println!(
        "files: {}, findings: {}, errors: {}, time: {elapsed:.2?}",
        result.files_checked,
        result.diagnostics.len(),
        result.errors.len()
    );
    for (code, n) in counts {
        println!("{code}: {n}");
    }
    assert!(result.files_checked > 0);
    // Every finding points inside its file.
    for d in &result.diagnostics {
        assert!(d.range.end().to_usize() <= d.file.text().len());
    }
}
