#[global_allocator]
static GLOBAL: mimalloc::MiMalloc = mimalloc::MiMalloc;

use std::process::ExitCode;

fn main() -> ExitCode {
    // Deep syntax trees need deep stacks (see `ignition_lint_linter::stack`).
    ignition_lint_linter::stack::run_with_stack(run)
}

fn run() -> ExitCode {
    let args: Vec<std::ffi::OsString> = std::env::args_os().collect();
    let environment = ignition_lint::Environment::from_process();
    // Unlocked handles: `ignition-lint server` reads and writes the standard
    // streams from its own threads, which would block on a held lock.
    let mut io = ignition_lint::Io {
        stdout: &mut std::io::stdout(),
        stderr: &mut std::io::stderr(),
        stdin: &mut std::io::stdin(),
        stdout_is_terminal: std::io::IsTerminal::is_terminal(&std::io::stdout()),
    };
    ExitCode::from(ignition_lint::run(args, &environment, &mut io) as u8)
}
