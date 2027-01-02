package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagManager;

/**
 * Q0663: {@code net/minecraft/tags/TagManager#m_203918_} (getTagDir).
 *
 * <p>Covers {@code patches/net/minecraft/tags/TagManager.java.patch#1.1}:
 * prefixes non-vanilla registry namespaces via {@code ForgeHooks.prefixNamespace}.
 */
public final class Q0663Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0663";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ResourceKey<Registry<Object>> customKey =
                ResourceKey.createRegistryKey(new ResourceLocation("q0663mod", "custom_reg"));
        record(ctx, "custom_namespace", TagManager.getTagDir(customKey));
        record(ctx, "vanilla_item", TagManager.getTagDir(Registries.ITEM));
    }

    private static void record(ScenarioContext ctx, String caseName, String dir) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("dir", dir);
        ctx.recordReturn("TagManager.getTagDir", out);
    }
}
