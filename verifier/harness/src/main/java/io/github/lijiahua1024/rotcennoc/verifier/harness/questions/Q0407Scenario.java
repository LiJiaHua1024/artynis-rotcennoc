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
 * Q0407: {@code net/minecraft/core/MappedRegistry#freeze}.
 *
 * <p>Covers {@code MappedRegistry.java.patch#3.2} (removing {@code byValue.forEach(bindValue)})
 * and {@code #4.1} (keeping {@code unregisteredIntrusiveHolders} non-null across freeze/unfreeze).
 */
public final class Q0407Scenario implements QuestionScenario {
    private static final ResourceKey<Registry<String>> REG_KEY_1 =
            ResourceKey.createRegistryKey(new ResourceLocation(TestMod.MOD_ID, "q0407_reg1"));
    private static final ResourceKey<Registry<String>> REG_KEY_2 =
            ResourceKey.createRegistryKey(new ResourceLocation(TestMod.MOD_ID, "q0407_reg2"));
    private static final ResourceKey<Registry<String>> REG_KEY_3 =
            ResourceKey.createRegistryKey(new ResourceLocation(TestMod.MOD_ID, "q0407_reg3"));

    @Override
    public String questionId() {
        return "Q0407";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: intrusive registry register -> freeze -> freeze again -> unfreeze -> createIntrusiveHolder -> register -> freeze.
        MappedRegistry<String> reg1 = new MappedRegistry<>(REG_KEY_1, Lifecycle.stable(), true);
        ResourceKey<String> keyA = ResourceKey.create(REG_KEY_1, new ResourceLocation(TestMod.MOD_ID, "a"));
        Holder.Reference<String> holderA = reg1.createIntrusiveHolder("alpha");
        reg1.register(keyA, "alpha", Lifecycle.stable());
        Registry<String> frozen1 = reg1.freeze();
        Registry<String> frozen1Again = reg1.freeze();
        recordBool(ctx, "initial_freeze_same", frozen1 == reg1 && frozen1Again == reg1 && holderA.isBound());

        // Catches #4.1: after unfreeze(), unregisteredIntrusiveHolders must still be non-null.
        reg1.unfreeze();
        boolean postUnfreezeSucceeded = false;
        boolean postUnfreezeNpe = false;
        boolean postUnfreezeBound = false;
        try {
            ResourceKey<String> keyB = ResourceKey.create(REG_KEY_1, new ResourceLocation(TestMod.MOD_ID, "b"));
            Holder.Reference<String> holderB = reg1.createIntrusiveHolder("beta");
            reg1.register(keyB, "beta", Lifecycle.stable());
            reg1.freeze();
            postUnfreezeSucceeded = true;
            postUnfreezeBound = holderB.isBound();
        } catch (NullPointerException npe) {
            postUnfreezeNpe = true;
        }
        JsonObject unfreezeOut = new JsonObject();
        unfreezeOut.addProperty("case", "unfreeze_then_create_intrusive");
        unfreezeOut.addProperty("succeeded", postUnfreezeSucceeded);
        unfreezeOut.addProperty("threwNpe", postUnfreezeNpe);
        unfreezeOut.addProperty("bound", postUnfreezeBound);
        ctx.recordReturn("MappedRegistry.freeze", unfreezeOut);

        // Case 2: orphan intrusive holder triggers IllegalStateException on freeze().
        MappedRegistry<String> reg2 = new MappedRegistry<>(REG_KEY_2, Lifecycle.stable(), true);
        reg2.createIntrusiveHolder("orphan");
        boolean orphanThrewIllegalState = false;
        try {
            reg2.freeze();
        } catch (IllegalStateException expected) {
            orphanThrewIllegalState = true;
        }
        recordBool(ctx, "orphan_intrusive_illegal_state", orphanThrewIllegalState);

        // Case 3: non-intrusive registry freeze covers null unregisteredIntrusiveHolders branch.
        MappedRegistry<String> reg3 = new MappedRegistry<>(REG_KEY_3, Lifecycle.stable(), false);
        ResourceKey<String> keyC = ResourceKey.create(REG_KEY_3, new ResourceLocation(TestMod.MOD_ID, "c"));
        Holder.Reference<String> holderC = reg3.register(keyC, "gamma", Lifecycle.stable());
        reg3.freeze();
        recordBool(ctx, "non_intrusive_freeze_bound", holderC.isBound());
    }

    private static void recordBool(ScenarioContext ctx, String caseName, boolean value) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("value", value);
        ctx.recordReturn("MappedRegistry.freeze", out);
    }
}
