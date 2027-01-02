package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.serialization.Lifecycle;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * Q0408: {@code net/minecraft/core/MappedRegistry#m_203704_} (registerMapping).
 *
 * <p>Covers both Forge changes in {@code patches/net/minecraft/core/MappedRegistry.java.patch}:
 * <ul>
 *   <li>#1.2: {@code markKnown();} recording the registry key in {@code MappedRegistry.getKnownRegistries()}</li>
 *   <li>#2.1: {@code reference.bindValue(value);} binding the holder value before {@code freeze()}</li>
 * </ul>
 */
public final class Q0408Scenario implements QuestionScenario {
    private static final ResourceLocation REG_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0408_test_registry");
    private static final ResourceKey<Registry<String>> REG_KEY =
            ResourceKey.createRegistryKey(REG_ID);
    private static final ResourceKey<String> ENTRY_A =
            ResourceKey.create(REG_KEY, new ResourceLocation(TestMod.MOD_ID, "q0408_entry_a"));

    @Override
    public String questionId() {
        return "Q0408";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        MappedRegistry<String> registry = new MappedRegistry<>(REG_KEY, Lifecycle.stable());
        Holder.Reference<String> ref = registry.registerMapping(0, ENTRY_A, "q0408_value_a", Lifecycle.stable());

        // Check both Forge effects immediately after registerMapping, before calling freeze().
        JsonObject beforeFreeze = new JsonObject();
        beforeFreeze.addProperty("case", "after_register_before_freeze");
        beforeFreeze.addProperty("knownContains", MappedRegistry.getKnownRegistries().contains(REG_ID));
        beforeFreeze.addProperty("refBound", ref.isBound());
        beforeFreeze.addProperty("refValue", ref.isBound() ? ref.value() : "UNBOUND");
        Holder.Reference<String> fetched = registry.getHolder(ENTRY_A).orElse(null);
        beforeFreeze.addProperty("fetchedBound", fetched != null && fetched.isBound());
        beforeFreeze.addProperty("fetchedValue",
                fetched != null && fetched.isBound() ? fetched.value() : "UNBOUND");
        ctx.recordReturn("MappedRegistry.registerMapping", beforeFreeze);

        registry.freeze();

        JsonObject afterFreeze = new JsonObject();
        afterFreeze.addProperty("case", "after_freeze");
        afterFreeze.addProperty("refBound", ref.isBound());
        afterFreeze.addProperty("refValue", ref.isBound() ? ref.value() : "UNBOUND");
        ctx.recordReturn("MappedRegistry.registerMapping", afterFreeze);
    }
}
