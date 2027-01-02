package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * Q1074: {@code net/minecraft/world/item/MilkBucketItem#m_5922_} (finishUsingItem).
 *
 * <p>Covers both Forge changes:
 * <ul>
 *   <li>#1.1: {@code if (!level.isClientSide) entity.curePotionEffects(stack);} before shrinking stack</li>
 *   <li>#2.1: removing unconditional {@code entity.removeAllEffects();}</li>
 * </ul>
 */
public final class Q1074Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1074";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Pig pig = EntityType.PIG.create(level);
        if (pig == null) {
            throw new IllegalStateException("Failed to create Pig");
        }
        pig.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        pig.setNoAi(true);
        pig.setNoGravity(true);
        try {
            pig.removeAllEffects();
            MobEffectInstance curable = new MobEffectInstance(MobEffects.REGENERATION, 600);
            MobEffectInstance nonCurable = new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 600);
            nonCurable.setCurativeItems(List.of(new ItemStack(Items.APPLE)));
            pig.addEffect(curable);
            pig.addEffect(nonCurable);

            ItemStack result = Items.MILK_BUCKET.finishUsingItem(new ItemStack(Items.MILK_BUCKET), level, pig);
            JsonObject out = new JsonObject();
            out.addProperty("hasRegenAfter", pig.hasEffect(MobEffects.REGENERATION));
            out.addProperty("hasSlownessAfter", pig.hasEffect(MobEffects.MOVEMENT_SLOWDOWN));
            out.addProperty("resultIsBucket", result.is(Items.BUCKET));
            ctx.recordReturn("MilkBucketItem.finishUsingItem", out);
        } finally {
            pig.removeAllEffects();
            pig.discard();
        }
    }
}
