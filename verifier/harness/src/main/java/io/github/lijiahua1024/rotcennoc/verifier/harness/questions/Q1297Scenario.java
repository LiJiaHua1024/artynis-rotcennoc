package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.StackedContents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

/**
 * Q1297: {@code net/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity}.
 *
 * <p>The split entry maps {@code AbstractFurnaceBlockEntity.java.patch#12.1} onto
 * {@code fillStackedContents}, while the actual added lines provide the Forge
 * {@code IItemHandler} capability handlers, {@code getCapability}, {@code invalidateCaps},
 * and {@code reviveCaps}. This scenario exercises both {@code fillStackedContents} and all
 * capability branches.
 */
public final class Q1297Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1297";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockPos pos = QuestionArena.ORIGIN.above();
        BlockState prev = level.getBlockState(pos);
        try {
            level.setBlock(pos, Blocks.FURNACE.defaultBlockState(), 3);
            BlockEntity be = level.getBlockEntity(pos);
            if (!(be instanceof FurnaceBlockEntity furnace)) {
                JsonObject err = new JsonObject();
                err.addProperty("missingFurnace", true);
                ctx.recordReturn("AbstractFurnaceBlockEntity.setup", err);
                return;
            }

            furnace.setItem(0, new ItemStack(Items.RAW_IRON, 3));
            furnace.setItem(1, new ItemStack(Items.COAL, 2));
            furnace.setItem(2, new ItemStack(Items.IRON_INGOT, 1));

            // Exercise fillStackedContents as well for completeness.
            StackedContents stacked = new StackedContents();
            furnace.fillStackedContents(stacked);
            JsonObject fillOut = new JsonObject();
            fillOut.addProperty("hasContents", !stacked.contents.isEmpty());
            fillOut.addProperty("rawIronCount", furnace.getItem(0).getCount());
            ctx.recordReturn("AbstractFurnaceBlockEntity.fillStackedContents", fillOut);

            // Facing UP / DOWN / NORTH / SOUTH / null branches for ITEM_HANDLER capability.
            LazyOptional<IItemHandler> up = furnace.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP);
            LazyOptional<IItemHandler> down = furnace.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.DOWN);
            LazyOptional<IItemHandler> north = furnace.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.NORTH);
            LazyOptional<IItemHandler> south = furnace.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.SOUTH);
            LazyOptional<IItemHandler> nullFace = furnace.getCapability(ForgeCapabilities.ITEM_HANDLER, null);
            LazyOptional<?> wrongCap = furnace.getCapability(ForgeCapabilities.ENERGY, Direction.UP);

            recordCap(ctx, "up", up);
            recordCap(ctx, "down", down);
            recordCap(ctx, "north", north);
            recordCap(ctx, "south", south);
            recordCap(ctx, "null_face", nullFace);

            JsonObject wrongOut = new JsonObject();
            wrongOut.addProperty("case", "energy_up");
            wrongOut.addProperty("present", wrongCap.isPresent());
            ctx.recordReturn("AbstractFurnaceBlockEntity.getCapability", wrongOut);

            // Invalidate caps: previous handles must become absent.
            furnace.invalidateCaps();
            JsonObject invOut = new JsonObject();
            invOut.addProperty("upPresent", up.isPresent());
            invOut.addProperty("downPresent", down.isPresent());
            invOut.addProperty("northPresent", north.isPresent());
            ctx.recordReturn("AbstractFurnaceBlockEntity.invalidateCaps", invOut);

            // Revive caps: new handles must become present again.
            furnace.reviveCaps();
            LazyOptional<IItemHandler> upRevived = furnace.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP);
            recordCap(ctx, "up_revived", upRevived);

            // Removed branch: !this.remove must prevent returning the sided handler.
            furnace.setRemoved();
            LazyOptional<IItemHandler> upRemoved = furnace.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP);
            JsonObject remOut = new JsonObject();
            remOut.addProperty("case", "up_removed");
            remOut.addProperty("present", upRemoved.isPresent());
            ctx.recordReturn("AbstractFurnaceBlockEntity.getCapability", remOut);
        } finally {
            level.setBlock(pos, prev, 3);
        }
    }

    private static void recordCap(ScenarioContext ctx, String caseName, LazyOptional<IItemHandler> cap) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("present", cap.isPresent());
        cap.ifPresent(handler -> {
            out.addProperty("slots", handler.getSlots());
            if (handler.getSlots() > 0) {
                ItemStack first = handler.getStackInSlot(0);
                out.addProperty("slot0Empty", first.isEmpty());
                out.addProperty("slot0Count", first.getCount());
                out.addProperty("slot0Id", net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(first.getItem()).toString());
            }
        });
        ctx.recordReturn("AbstractFurnaceBlockEntity.getCapability", out);
    }
}
