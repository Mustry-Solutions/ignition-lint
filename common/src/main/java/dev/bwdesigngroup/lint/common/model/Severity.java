package dev.bwdesigngroup.lint.common.model;

import com.inductiveautomation.ignition.common.gson.annotations.SerializedName;
import java.util.Locale;

/** Severity of a finding, worst first. */
public enum Severity {
    @SerializedName("error")
    ERROR,
    @SerializedName("warning")
    WARNING,
    @SerializedName("info")
    INFO;

    /** The linter's spelling ({@code "error"}, {@code "warning"}, {@code "info"}). */
    public String wireName() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Parses the linter's spelling; anything unknown counts as {@link #INFO}. */
    public static Severity parse(String text) {
        if (text != null) {
            switch (text.toLowerCase(Locale.ROOT)) {
                case "error":
                    return ERROR;
                case "warning":
                    return WARNING;
                default:
                    break;
            }
        }
        return INFO;
    }
}
