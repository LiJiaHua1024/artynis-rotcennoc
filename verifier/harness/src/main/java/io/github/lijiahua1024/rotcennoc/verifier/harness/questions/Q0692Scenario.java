package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.Level;
import net.minecraftforge.fluids.FluidType;

import java.util.UUID;

/**
 * Q0692: {@code net/minecraft/world/entity/Entity#m_5843_} (canSpawnSprintParticle).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#16.1}:
 * adding {@code && !this.isInFluidType()}.
 */
public final class Q0692Scenario implements QuestionScenario {
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000692");

    @Override
    public String questionId() {
        return "Q0692";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestPig pig = new TestPig(level);
        pig.setUUID(PIG_UUID);
        try {
            pig.setSprinting(true);
            boolean dry = pig.canSpawnSprintParticle();

            pig.invokeSetFluidTypeHeight(TestMod.TEST_CUSTOM_FLUID_TYPE.get(), 0.5D);
            boolean inCustomFluid = pig.canSpawnSprintParticle();

            pig.setSprinting(false);
            boolean notSprinting = pig.canSpawnSprintParticle();

            JsonObject out = new JsonObject();
            out.addProperty("dry", dry);
            out.addProperty("inCustomFluid", inCustomFluid);
            out.addProperty("notSprinting", notSprinting);
            ctx.recordReturn("Entity.canSpawnSprintParticle", out);
        } finally {
            pig.discard();
        }
    }

    private static final class TestPig extends Pig {
        TestPig(Level level) {
            super(EntityType.PIG, level);
        }

        void invokeSetFluidTypeHeight(FluidType type, double height) {
            this.setFluidTypeHeight(type, height);
        }
    }
}
