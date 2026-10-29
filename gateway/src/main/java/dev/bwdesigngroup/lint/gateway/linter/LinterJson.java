package dev.bwdesigngroup.lint.gateway.linter;

import com.inductiveautomation.ignition.common.gson.JsonArray;
import com.inductiveautomation.ignition.common.gson.JsonElement;
import com.inductiveautomation.ignition.common.gson.JsonObject;
import com.inductiveautomation.ignition.common.gson.JsonParseException;
import com.inductiveautomation.ignition.common.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;

/** Reads the linter's JSON report (an array of diagnostics, snake_case keys). */
public final class LinterJson {
    private LinterJson() {}

    /**
     * @throws IllegalArgumentException when the text is not the linter's JSON report
     */
    public static List<Diagnostic> parse(String json) {
        JsonElement root;
        try {
            root = JsonParser.parseString(json == null ? "" : json.trim());
        } catch (JsonParseException e) {
            throw new IllegalArgumentException("unreadable linter output: " + e.getMessage(), e);
        }
        if (!root.isJsonArray()) {
            throw new IllegalArgumentException("unexpected linter output: not a JSON array");
        }
        List<Diagnostic> out = new ArrayList<>();
        for (JsonElement e : root.getAsJsonArray()) {
            if (e.isJsonObject()) {
                out.add(diagnostic(e.getAsJsonObject()));
            }
        }
        return out;
    }

    private static Diagnostic diagnostic(JsonObject o) {
        return new Diagnostic(
                string(o, "code"),
                string(o, "name"),
                string(o, "severity"),
                string(o, "message"),
                string(o, "filename"),
                position(o, "location"),
                position(o, "end_location"),
                string(o, "node_path"),
                string(o, "fingerprint"),
                fix(o.get("fix")),
                string(o, "url"));
    }

    private static Diagnostic.Fix fix(JsonElement e) {
        if (e == null || !e.isJsonObject()) {
            return null;
        }
        JsonObject o = e.getAsJsonObject();
        List<Diagnostic.Edit> edits = new ArrayList<>();
        JsonElement list = o.get("edits");
        if (list != null && list.isJsonArray()) {
            for (JsonElement item : (JsonArray) list) {
                if (item.isJsonObject()) {
                    JsonObject edit = item.getAsJsonObject();
                    edits.add(
                            new Diagnostic.Edit(
                                    string(edit, "filename"),
                                    string(edit, "content"),
                                    position(edit, "location"),
                                    position(edit, "end_location"),
                                    integer(edit, "offset"),
                                    integer(edit, "end_offset")));
                }
            }
        }
        Diagnostic.UnsafeReason reason = null;
        JsonElement r = o.get("unsafe_reason");
        if (r != null && r.isJsonObject()) {
            JsonObject ro = r.getAsJsonObject();
            reason =
                    new Diagnostic.UnsafeReason(
                            string(ro, "message"),
                            string(ro, "what"),
                            string(ro, "filename"),
                            position(ro, "location"));
        }
        return new Diagnostic.Fix(
                string(o, "applicability"), string(o, "message"), List.copyOf(edits), reason);
    }

    private static Diagnostic.Position position(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || !e.isJsonObject()) {
            return null;
        }
        JsonObject p = e.getAsJsonObject();
        Integer row = integer(p, "row");
        Integer column = integer(p, "column");
        return row == null || column == null ? null : new Diagnostic.Position(row, column);
    }

    private static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private static Integer integer(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsInt();
    }
}
