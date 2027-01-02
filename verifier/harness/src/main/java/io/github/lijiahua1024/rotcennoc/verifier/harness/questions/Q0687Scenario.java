package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.fluids.FluidType;

import java.util.UUID;

/**
 * Q0687: {@code net/minecraft/world/entity/Entity#m_204036_} (getFluidHeight).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#39.2}:
 * redirecting {@code FluidTags.WATER} and {@code FluidTags.LAVA} to {@code getFluidTypeHeight(...)}.
 */
public final class Q0687Scenario implements QuestionScenario {
    private static final UUID PIG_UUID = UUID.fromString("00000000-0000-4000-8000-000000000687");
    private static final TagKey<Fluid> OTHER_TAG = FluidTags.create(new ResourceLocation(TestMod.MOD_ID, "q0687_other"));

    @Override
    public String questionId() {
        return "Q0687";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TestPig pig = new TestPig(level);
        pig.setUUID(PIG_UUID);
        try {
            pig.invokeSetFluidTypeHeight(ForgeMod.WATER_TYPE.get(), 0.75D);
            pig.invokeSetFluidTypeHeight(ForgeMod.LAVA_TYPE.get(), 0.40D);

            JsonObject out = new JsonObject();
            out.addProperty("water", NbtJson.d(pig.getFluidHeight(FluidTags.WATER)));
            out.addProperty("lava", NbtJson.d(pig.getFluidHeight(FluidTags.LAVA)));
            out.addProperty("other", NbtJson.d(pig.getFluidHeight(OTHER_TAG)));
            ctx.recordReturn("Entity.getFluidHeight", out);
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
