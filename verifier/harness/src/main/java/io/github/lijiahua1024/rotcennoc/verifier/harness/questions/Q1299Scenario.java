package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

/**
 * Q1299: {@code net/minecraft/world/level/block/entity/BaseContainerBlockEntity#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/BaseContainerBlockEntity.java.patch#1.1}:
 * initializing {@code itemHandler} capability and exposing {@code getCapability}, {@code invalidateCaps},
 * and {@code reviveCaps}.
 */
public final class Q1299Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1299";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(POS, Blocks.BARREL.defaultBlockState(), Block.UPDATE_CLIENTS);
        try {
            BarrelBlockEntity be = (BarrelBlockEntity) level.getBlockEntity(POS);
            JsonObject out = new JsonObject();
            out.add("initial", describe(be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP)));
            out.addProperty("energyPresent", be.getCapability(ForgeCapabilities.ENERGY, null).isPresent());

            be.invalidateCaps();
            out.addProperty("presentAfterInvalidate", be.getCapability(ForgeCapabilities.ITEM_HANDLER, null).isPresent());

            be.reviveCaps();
            out.add("afterRevive", describe(be.getCapability(ForgeCapabilities.ITEM_HANDLER, null)));

            be.setRemoved();
            out.addProperty("presentAfterRemoved", be.getCapability(ForgeCapabilities.ITEM_HANDLER, null).isPresent());
            ctx.recordReturn("BaseContainerBlockEntity.<init>", out);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static JsonObject describe(LazyOptional<IItemHandler> cap) {
        JsonObject obj = new JsonObject();
        obj.addProperty("present", cap.isPresent());
        cap.ifPresent(h -> obj.addProperty("slots", h.getSlots()));
        return obj;
    }
}
