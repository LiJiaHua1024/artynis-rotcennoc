package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.particles.ItemParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Q0415: {@code net/minecraft/core/particles/ItemParticleOption#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/core/particles/ItemParticleOption.java.patch#1.1}:
 * copying the input {@link ItemStack} so subsequent mutations do not alter the particle option.
 */
public final class Q0415Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0415";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ItemStack stack = new ItemStack(Items.APPLE, 5);
        ItemParticleOption opt = new ItemParticleOption(ParticleTypes.ITEM, stack);
        stack.setCount(1);

        JsonObject out = new JsonObject();
        out.addProperty("sourceCountAfter", stack.getCount());
        out.addProperty("optionCountAfter", opt.getItem().getCount());
        out.addProperty("sameInstance", opt.getItem() == stack);
        ctx.recordReturn("ItemParticleOption.init", out);
    }
}
