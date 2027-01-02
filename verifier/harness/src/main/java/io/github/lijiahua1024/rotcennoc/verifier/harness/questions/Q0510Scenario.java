package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.RegistryDataLoader;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ExtraCodecs;

import java.util.List;

/**
 * Q0510: {@code net/minecraft/resources/RegistryDataLoader#m_246502_} (registryDirPath).
 *
 * <p>Covers {@code patches/net/minecraft/resources/RegistryDataLoader.java.patch#1.1}:
 * uses {@code ForgeHooks.prefixNamespace(id)} so non-minecraft registry namespaces become directory prefixes.
 */
public final class Q0510Scenario implements QuestionScenario {
    private static final ResourceKey<Registry<JsonElement>> PREFIXED_KEY =
            ResourceKey.createRegistryKey(new ResourceLocation("loot_tables", "blocks"));
    private static final ResourceKey<Registry<JsonElement>> VANILLA_KEY =
            ResourceKey.createRegistryKey(new ResourceLocation("minecraft", "loot_tables/blocks"));
    private static final ResourceLocation TEST_LOOT_ID =
            new ResourceLocation(TestMod.MOD_ID, "test_break_block");
    private static final ResourceLocation STONE_LOOT_ID =
            new ResourceLocation("minecraft", "stone");

    @Override
    public String questionId() {
        return "Q0510";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        RegistryAccess.Frozen loaded = RegistryDataLoader.load(
                server.getResourceManager(),
                server.registryAccess(),
                List.of(
                        new RegistryDataLoader.RegistryData<>(PREFIXED_KEY, ExtraCodecs.JSON),
                        new RegistryDataLoader.RegistryData<>(VANILLA_KEY, ExtraCodecs.JSON)
                )
        );
        record(ctx, "prefixed_namespace", loaded.registryOrThrow(PREFIXED_KEY));
        record(ctx, "vanilla_namespace", loaded.registryOrThrow(VANILLA_KEY));
    }

    private static void record(ScenarioContext ctx, String caseName, Registry<JsonElement> registry) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hasTestBreakBlock", registry.containsKey(TEST_LOOT_ID));
        out.addProperty("hasStone", registry.containsKey(STONE_LOOT_ID));
        out.addProperty("nonEmpty", !registry.keySet().isEmpty());
        ctx.recordReturn("RegistryDataLoader.registryDirPath", out);
    }
}
