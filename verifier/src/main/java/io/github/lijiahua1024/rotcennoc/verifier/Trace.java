package io.github.lijiahua1024.rotcennoc.verifier;

import com.google.gson.JsonObject;

import java.util.List;

/** One scenario run on one side, as read from a trace file. */
public record Trace(String scenario, long seed, String side, List<Entry> entries, Status status, String error) {
    public static final int FORMAT = 1;

    public enum Status {
        COMPLETED, CRASHED
    }

    /**
     * @param index   position in the file, starting at 0
     * @param channel entries keep their order within a channel; order across channels is not compared
     * @param tick    game tick relative to the start of the scenario
     */
    public record Entry(int index, String channel, long tick, String kind, String name, JsonObject data) {
        public String label() {
            return kind + ":" + name;
        }
    }
}
