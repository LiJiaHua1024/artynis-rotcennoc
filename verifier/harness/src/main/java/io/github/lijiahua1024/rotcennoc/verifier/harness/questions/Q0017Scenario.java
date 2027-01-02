package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import it.unimi.dsi.fastutil.Hash;
import net.minecraft.Util;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Q0017: {@code net/minecraft/Util#<clinit>} ({@code patches/net/minecraft/Util.java.patch#1.1}).
 *
 * <p>Exercises {@link Util} static initialization and helper functions backed by its inner classes.
 */
public final class Q0017Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0017";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        JsonObject out = new JsonObject();
        out.addProperty("platform", Util.getPlatform().name());

        List<String> built = Util.make(new ArrayList<>(), list -> {
            list.add("alpha");
            list.add("beta");
        });
        JsonArray arr = new JsonArray();
        for (String s : built) {
            arr.add(s);
        }
        out.add("madeList", arr);

        final int[] calls = new int[]{0};
        Function<String, Integer> memoized = Util.memoize(s -> {
            calls[0]++;
            return s.length();
        });
        out.addProperty("memo1", memoized.apply("forge"));
        out.addProperty("memo2", memoized.apply("forge"));
        out.addProperty("memoCalls", calls[0]);

        Hash.Strategy<Object> identity = Util.identityStrategy();
        String a = new String("same");
        String b = new String("same");
        out.addProperty("identitySameRef", identity.equals(a, a));
        out.addProperty("identityDiffRef", identity.equals(a, b));
        out.addProperty("appleDescId", Util.makeDescriptionId("item", new ResourceLocation("minecraft", "apple")));

        ctx.recordReturn("Util.clinit", out);
    }
}
