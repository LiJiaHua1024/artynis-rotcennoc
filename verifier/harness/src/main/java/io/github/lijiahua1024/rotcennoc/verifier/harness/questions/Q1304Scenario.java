package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

/**
 * Q1304: {@code net/minecraft/world/level/block/entity/BrewingStandBlockEntity#<init>}.
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/entity/BrewingStandBlockEntity.java.patch#4.1}:
 * initializing {@code SidedInvWrapper} handlers and exposing {@code getCapability}, {@code invalidateCaps},
 * and {@code reviveCaps}. Recording {@code getSlots()} and item validity distinguishes the sided wrappers
 * from the inherited {@code BaseContainerBlockEntity} unsided {@code InvWrapper} (5 slots).
 */
public final class Q1304Scenario implements QuestionScenario {
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1304";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        level.setBlock(POS, Blocks.BREWING_STAND.defaultBlockState(), Block.UPDATE_CLIENTS);
        try {
            BrewingStandBlockEntity be = (BrewingStandBlockEntity) level.getBlockEntity(POS);
            JsonObject out = new JsonObject();
            out.add("up", describeHandler(be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP)));
            out.add("down", describeHandler(be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.DOWN)));
            out.add("north", describeHandler(be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.NORTH)));
            out.add("east", describeHandler(be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.EAST)));
            out.add("nullSide", describeHandler(be.getCapability(ForgeCapabilities.ITEM_HANDLER, null)));
            out.addProperty("energyPresent", be.getCapability(ForgeCapabilities.ENERGY, Direction.UP).isPresent());

            be.invalidateCaps();
            out.addProperty("upAfterInvalidate", be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).isPresent());

            be.reviveCaps();
            out.add("upAfterRevive", describeHandler(be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP)));

            be.setRemoved();
            out.addProperty("upAfterRemoved", be.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).isPresent());
            ctx.recordReturn("BrewingStandBlockEntity.<init>", out);
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static JsonObject describeHandler(LazyOptional<IItemHandler> cap) {
        JsonObject obj = new JsonObject();
        obj.addProperty("present", cap.isPresent());
        cap.ifPresent(handler -> {
            obj.addProperty("slots", handler.getSlots());
            if (handler.getSlots() > 0) {
                obj.addProperty("slot0AcceptsWart", handler.isItemValid(0, new ItemStack(Items.NETHER_WART)));
                obj.addProperty("slot0AcceptsBlaze", handler.isItemValid(0, new ItemStack(Items.BLAZE_POWDER)));
                obj.addProperty("slot0AcceptsBottle", handler.isItemValid(0, new ItemStack(Items.GLASS_BOTTLE)));
            }
        });
        return obj;
    }
}
