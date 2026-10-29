package dev.bwdesigngroup.lint.gateway.linter;

/** The gateway cannot run the linter; the message says why, for the Designer to show. */
public final class LinterUnavailableException extends Exception {
    public LinterUnavailableException(String message) {
        super(message);
    }

    public LinterUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
