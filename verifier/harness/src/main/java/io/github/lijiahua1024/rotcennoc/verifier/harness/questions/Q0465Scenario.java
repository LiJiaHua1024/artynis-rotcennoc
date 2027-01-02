package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.locale.Language;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.Map;

/**
 * Q0465: {@code net/minecraft/locale/Language#m_128118_} (loadDefault).
 *
 * <p>Covers both changes in {@code patches/net/minecraft/locale/Language.java.patch}:
 * <ul>
 *   <li>#1.1: wraps the built map in a mutable {@code HashMap} and passes it to {@code LanguageHook.captureLanguageMap(map)}</li>
 *   <li>#2.1: overrides {@code getLanguageData()} on the anonymous {@code Language} instance to return {@code map}</li>
 * </ul>
 */
public final class Q0465Scenario implements QuestionScenario {
    private static final String PROBE_KEY = "rotcennoc.q0465.mutability_probe";

    @Override
    public String questionId() {
        return "Q0465";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Language lang = Language.getInstance();
        Map<String, String> data = lang.getLanguageData();

        JsonObject out = new JsonObject();
        out.addProperty("hasEntries", !data.isEmpty());
        out.addProperty("hasVanillaKey", data.containsKey("block.minecraft.stone"));
        out.addProperty("hasForgeKey", data.containsKey("fml.menu.mods")
                || data.containsKey("forge.network.negotiation.failure.mod")
                || data.containsKey("forge.configgui.enableGlobalConfig"));
        out.addProperty("vanillaLookupMatches",
                lang.getOrDefault("block.minecraft.stone").equals(data.get("block.minecraft.stone")));

        boolean mutable = false;
        boolean hadProbe = data.containsKey(PROBE_KEY);
        String prevProbe = hadProbe ? data.get(PROBE_KEY) : null;
        try {
            data.put(PROBE_KEY, "ok");
            mutable = "ok".equals(lang.getOrDefault(PROBE_KEY));
        } catch (UnsupportedOperationException ex) {
            mutable = false;
        } finally {
            if (mutable) {
                if (hadProbe) {
                    data.put(PROBE_KEY, prevProbe);
                } else {
                    data.remove(PROBE_KEY);
                }
            }
        }
        out.addProperty("mapMutable", mutable);
        ctx.recordReturn("Language.loadDefault", out);
    }
}
