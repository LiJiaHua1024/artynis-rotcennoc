package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;

/**
 * Q1295: {@code net/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity#m_183515_} (saveAdditional).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity.java.patch#4.1}:
 * saving {@code BurnTime}, {@code CookTime}, and {@code CookTimeTotal} as {@code int} instead of {@code short}.
 */
public final class Q1295Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1295";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        FurnaceBlockEntity be = new FurnaceBlockEntity(QuestionArena.ORIGIN, Blocks.FURNACE.defaultBlockState());
        CompoundTag in = new CompoundTag();
        in.putInt("BurnTime", 40000);
        in.putInt("CookTime", 40000);
        in.putInt("CookTimeTotal", 40000);
        be.load(in);

        CompoundTag saved = be.saveWithoutMetadata();
        JsonObject out = new JsonObject();
        out.addProperty("burnTime", saved.getInt("BurnTime"));
        out.addProperty("burnTimeType", saved.getTagType("BurnTime"));
        out.addProperty("cookTime", saved.getInt("CookTime"));
        out.addProperty("cookTimeType", saved.getTagType("CookTime"));
        out.addProperty("cookTimeTotal", saved.getInt("CookTimeTotal"));
        out.addProperty("cookTimeTotalType", saved.getTagType("CookTimeTotal"));
        ctx.recordReturn("AbstractFurnaceBlockEntity.saveAdditional", out);
    }
}
