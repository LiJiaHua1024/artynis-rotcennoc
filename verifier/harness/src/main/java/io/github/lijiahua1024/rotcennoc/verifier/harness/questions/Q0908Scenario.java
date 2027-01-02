package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestCounterCapability;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

/**
 * Q0908: {@code net/minecraft/world/entity/player/Inventory#m_36047_} (addResource).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Inventory.java.patch#2.1}:
 * copying the input {@link ItemStack} (preserving capabilities) instead of calling {@code new ItemStack(item, 0)}.
 */
public final class Q0908Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0908";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0908Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        int origDefaultCap = TestHooks.defaultItemCapValue;
        try {
            TestHooks.defaultItemCapValue = 0;
            player.getInventory().clearContent();

            ItemStack src = new ItemStack(TestMod.TEST_CAP_ITEM.get(), 1);
            src.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(42));
            int srcCapBefore = src.getCapability(TestCounterCapability.CAPABILITY)
                    .map(TestCounterCapability.ITestCounter::getValue).orElse(-1);

            boolean added = player.getInventory().add(0, src);
            ItemStack stored = player.getInventory().getItem(0);
            int storedCap = stored.getCapability(TestCounterCapability.CAPABILITY)
                    .map(TestCounterCapability.ITestCounter::getValue).orElse(-1);

            JsonObject out = new JsonObject();
            out.addProperty("srcCapBefore", srcCapBefore);
            out.addProperty("added", added);
            out.addProperty("storedCount", stored.getCount());
            out.addProperty("storedCap", storedCap);
            ctx.recordReturn("Inventory.addResource", out);
        } finally {
            TestHooks.defaultItemCapValue = origDefaultCap;
            player.getInventory().clearContent();
        }
    }
}
