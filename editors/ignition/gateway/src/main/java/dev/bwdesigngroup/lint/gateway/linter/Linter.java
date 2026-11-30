package dev.bwdesigngroup.lint.gateway.linter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

/** Runs the linter's command line in the gateway data folder. */
public interface Linter {

    /**
     * @param exitCode 0 or 1 for a run that produced its output, 2 for a usage or configuration
     *     error
     */
    record Result(int exitCode, byte[] stdout, String stderr, long durationMs) {}

    /**
     * Runs {@code linter <args>} with {@code stdin} (or nothing) on standard input.
     *
     * @throws IOException the process could not start or did not finish within the timeout
     */
    Result run(List<String> args, byte[] stdin, Duration timeout)
            throws IOException, InterruptedException;
}
