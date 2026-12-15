package org.ignitionlint.gateway.linter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LinterProcessTest {
    @TempDir Path temp;

    @Test
    void passesTheGatewayTargetToProjectAndStdinChecks() throws Exception {
        Path java = Path.of(ProcessHandle.current().info().command().orElseThrow());
        Path classes =
                Path.of(Probe.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<String> args = List.of("-cp", classes.toString(), Probe.class.getName());

        for (String target : List.of("8.3.8", "2027.2.0-beta3", LinterInstaller.bundledTarget())) {
            LinterProcess process = new LinterProcess(java, temp, 2, target);
            for (byte[] input : new byte[][] {null, "{}".getBytes(StandardCharsets.UTF_8)}) {
                Linter.Result run = process.run(args, input, Duration.ofSeconds(10));
                assertEquals(0, run.exitCode(), run.stderr());
                assertEquals(target, new String(run.stdout(), StandardCharsets.UTF_8));
            }
        }
    }

    /** Stand-in for the CLI that reads its target from the child process environment. */
    public static class Probe {
        public static void main(String[] args) {
            System.out.print(System.getenv("IGNITION_LINT_GATEWAY_VERSION"));
        }
    }
}
