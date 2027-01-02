package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;

import java.util.UUID;

/**
 * Q0721: {@code net/minecraft/world/entity/LivingEntity#m_203347_} (jumpInLiquid).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#38.5}:
 * multiplying vertical liquid jump impulse by {@code ForgeMod.SWIM_SPEED}.
 */
public final class Q0721Scenario implements QuestionScenario {
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000721");

    @Override
    public String questionId() {
        return "Q0721";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestPig pig = new TestPig(level);
        pig.setUUID(PIG_UUID);
        pig.setNoAi(true);
        try {
            runCase(ctx, pig, "swim_speed_default", 1.0D);
            runCase(ctx, pig, "swim_speed_boosted", 2.5D);
        } finally {
            pig.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, TestPig pig, String caseName, double swimSpeed) {
        pig.getAttribute(ForgeMod.SWIM_SPEED.get()).setBaseValue(swimSpeed);
        pig.setDeltaMovement(Vec3.ZERO);
        pig.invokeJumpInLiquid(FluidTags.WATER);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("swimSpeed", NbtJson.d(swimSpeed));
        out.addProperty("deltaY", NbtJson.d(pig.getDeltaMovement().y));
        ctx.recordReturn("LivingEntity.jumpInLiquid", out);
    }

    private static final class TestPig extends Pig {
        TestPig(Level level) {
            super(EntityType.PIG, level);
        }

        void invokeJumpInLiquid(TagKey<Fluid> fluidTag) {
            this.jumpInLiquid(fluidTag);
        }
    }
}
