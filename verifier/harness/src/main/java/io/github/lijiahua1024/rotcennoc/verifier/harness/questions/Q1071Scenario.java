package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestCounterCapability;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Q1071: {@code net/minecraft/world/item/ItemStack#m_41777_} (copy).
 *
 * <p>Covers {@code ItemStack.java.patch#12.1}:
 * {@code new ItemStack(this.getItem(), this.count, this.serializeCaps())}.
 */
public final class Q1071Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1071";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: Cap-bearing stack with modified capability value + custom NBT tag + popTime.
        ItemStack capStack = new ItemStack(TestMod.TEST_CAP_ITEM.get(), 1);
        capStack.getOrCreateTag().putString("note", "q1071");
        capStack.setPopTime(3);
        capStack.getCapability(TestCounterCapability.CAPABILITY).ifPresent(c -> c.setValue(42));
        ItemStack capCopy = capStack.copy();
        int copiedCapVal = capCopy.getCapability(TestCounterCapability.CAPABILITY)
                .map(TestCounterCapability.ITestCounter::getValue)
                .orElse(-1);

        JsonObject out1 = new JsonObject();
        out1.addProperty("case", "cap_stack_copy");
        out1.addProperty("copiedCapValue", copiedCapVal);
        out1.addProperty("copiedPopTime", capCopy.getPopTime());
        out1.add("copiedStack", NbtJson.itemStack(capCopy));
        ctx.recordReturn("ItemStack.copy", out1);

        // Case 2: Empty stack copy branch.
        ItemStack emptyCopy = ItemStack.EMPTY.copy();
        JsonObject out2 = new JsonObject();
        out2.addProperty("case", "empty_copy");
        out2.addProperty("empty", emptyCopy.isEmpty());
        ctx.recordReturn("ItemStack.copy", out2);

        // Case 3: Plain vanilla stack without tag.
        ItemStack appleCopy = new ItemStack(Items.APPLE, 5).copy();
        JsonObject out3 = new JsonObject();
        out3.addProperty("case", "plain_apple_copy");
        out3.addProperty("count", appleCopy.getCount());
        out3.addProperty("hasTag", appleCopy.hasTag());
        ctx.recordReturn("ItemStack.copy", out3);
    }
}
