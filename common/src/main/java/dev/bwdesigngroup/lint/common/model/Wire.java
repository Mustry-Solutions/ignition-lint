package dev.bwdesigngroup.lint.common.model;

import com.inductiveautomation.ignition.common.gson.Gson;
import com.inductiveautomation.ignition.common.gson.GsonBuilder;

/**
 * One Gson for every wire encoding: RPC (as JSON strings), push notifications and REST. Ignition's
 * shaded Gson (2.10, record capable), so nothing is bundled.
 */
public final class Wire {
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    public static final Gson PRETTY =
            new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    private Wire() {}
}
