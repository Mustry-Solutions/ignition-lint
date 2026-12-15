package org.ignitionlint.gateway.linter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * {@link Linter} as a child process. At most {@code maxParallel} runs at a time (at least two, so a
 * project check never holds up the lint of the file a user is typing in), so a burst of Designer
 * requests queues instead of starving the gateway.
 */
public final class LinterProcess implements Linter {
    private final Path executable;
    private final Path workingDir;
    private final Semaphore permits;
    private final String target;

    public LinterProcess(Path executable, Path workingDir, int maxParallel, String target) {
        this.executable = executable;
        this.workingDir = workingDir;
        this.target = target;
        this.permits = new Semaphore(Math.max(2, maxParallel), true);
    }

    public Path executable() {
        return executable;
    }

    @Override
    public Result run(List<String> args, byte[] stdin, Duration timeout)
            throws IOException, InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        if (!permits.tryAcquire(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
            throw new IOException("the linter is busy; try again");
        }
        try {
            return runOnce(args, stdin, deadline);
        } finally {
            permits.release();
        }
    }

    private Result runOnce(List<String> args, byte[] stdin, long deadline)
            throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(args.size() + 1);
        command.add(executable.toString());
        command.addAll(args);
        ProcessBuilder builder = new ProcessBuilder(command).directory(workingDir.toFile());
        // Older pinned binaries ignore the variable. A project can still set its own target.
        if (target != null) {
            builder.environment().put("IGNITION_LINT_GATEWAY_VERSION", target);
        }
        builder.environment().put("NO_COLOR", "1");
        builder.environment().remove("CLICOLOR_FORCE");
        long start = System.nanoTime();
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new IOException("could not start " + executable + ": " + e.getMessage(), e);
        }
        Drain out = new Drain(process.getInputStream(), "stdout");
        Drain err = new Drain(process.getErrorStream(), "stderr");
        out.start();
        err.start();
        // On its own thread, so a linter that stops reading is still bounded by the deadline.
        Thread feed =
                new Thread(
                        () -> {
                            try (OutputStream in = process.getOutputStream()) {
                                if (stdin != null) {
                                    in.write(stdin);
                                }
                            } catch (IOException e) {
                                // The linter exited before reading all of its input; its exit
                                // code tells why.
                            }
                        },
                        "IgnitionLint-linter-stdin");
        feed.setDaemon(true);
        feed.start();
        try {
            long remaining = deadline - System.nanoTime();
            if (!process.waitFor(Math.max(0, remaining), TimeUnit.NANOSECONDS)) {
                throw new IOException(
                        "the linter did not finish within "
                                + TimeUnit.NANOSECONDS.toSeconds(deadline - start)
                                + " s");
            }
        } finally {
            // a timeout, or the gateway stopping the thread: never leave the process behind
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
        out.join(5_000);
        err.join(5_000);
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        return new Result(
                process.exitValue(),
                out.bytes(),
                new String(err.bytes(), StandardCharsets.UTF_8),
                durationMs);
    }

    /** Reads one of the process's streams to the end on its own thread. */
    private static final class Drain extends Thread {
        private final InputStream stream;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

        Drain(InputStream stream, String name) {
            super("IgnitionLint-linter-" + name);
            this.stream = stream;
            setDaemon(true);
        }

        @Override
        public void run() {
            try (InputStream in = stream) {
                in.transferTo(buffer);
            } catch (IOException e) {
                // the process was killed; keep what was read
            }
        }

        synchronized byte[] bytes() {
            return buffer.toByteArray();
        }
    }
}
