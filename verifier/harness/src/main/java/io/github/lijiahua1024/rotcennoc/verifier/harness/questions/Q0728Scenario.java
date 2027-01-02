package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.fluids.FluidType;

import java.util.UUID;

/**
 * Q0728: {@code net/minecraft/world/entity/LivingEntity#m_21208_} (goDownInWater).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#38.3}:
 * delegating {@code goDownInWater()} to {@code this.sinkInFluid(ForgeMod.WATER_TYPE.get())}.
 */
public final class Q0728Scenario implements QuestionScenario {
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000728");

    @Override
    public String questionId() {
        return "Q0728";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestPig pig = new TestPig(level);
        pig.setUUID(PIG_UUID);
        pig.setDeltaMovement(Vec3.ZERO);
        pig.invokeGoDownInWater();

        JsonObject out = new JsonObject();
        out.addProperty("motionY", NbtJson.d(pig.getDeltaMovement().y));
        ctx.recordReturn("LivingEntity.goDownInWater", out);
        pig.discard();
    }

    private static final class TestPig extends Pig {
        TestPig(Level level) {
            super(EntityType.PIG, level);
        }

        @Override
        public void sinkInFluid(FluidType type) {
            double dy = (type == ForgeMod.WATER_TYPE.get()) ? -0.125 : -0.25;
            this.setDeltaMovement(this.getDeltaMovement().add(0.0, dy, 0.0));
        }

        void invokeGoDownInWater() {
            this.goDownInWater();
        }
    }
}
