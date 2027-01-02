package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

/**
 * Q1309: {@code net/minecraft/world/level/block/entity/ChiseledBookShelfBlockEntity#<init>}.
 *
 * <p>Covers {@code ChiseledBookShelfBlockEntity.java.patch#1.1}: initialization of the
 * {@code itemHandler} {@link LazyOptional} and its {@link IItemHandler} capability exposure.
 */
public final class Q1309Scenario implements QuestionScenario {
    private static final BlockPos SHELF_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1309";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        // Case 1: Directly constructed ChiseledBookShelfBlockEntity.
        ChiseledBookShelfBlockEntity direct =
                new ChiseledBookShelfBlockEntity(SHELF_POS, Blocks.CHISELED_BOOKSHELF.defaultBlockState());
        recordCapabilityProbe(ctx, "direct_ctor_null_side", direct, null);
        recordCapabilityProbe(ctx, "direct_ctor_north", direct, Direction.NORTH);

        // Case 2: Placed in world; insert/extract book via IItemHandler and test invalidate/revive.
        try {
            level.setBlock(SHELF_POS, Blocks.CHISELED_BOOKSHELF.defaultBlockState(), 3);
            BlockEntity be = level.getBlockEntity(SHELF_POS);
            if (!(be instanceof ChiseledBookShelfBlockEntity shelf)) {
                JsonObject missing = new JsonObject();
                missing.addProperty("case", "world_placed");
                missing.addProperty("foundShelf", false);
                ctx.recordReturn("ChiseledBookShelfBlockEntity.itemHandler", missing);
                return;
            }
            recordCapabilityProbe(ctx, "world_placed_null_side", shelf, null);
            recordCapabilityProbe(ctx, "world_placed_energy_absent", shelf, null, false);
            recordInsertAndExtract(ctx, shelf);

            shelf.invalidateCaps();
            recordCapabilityProbe(ctx, "after_invalidate", shelf, null);

            shelf.reviveCaps();
            recordCapabilityProbe(ctx, "after_revive", shelf, null);
        } finally {
            level.setBlock(SHELF_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void recordCapabilityProbe(ScenarioContext ctx, String caseName,
                                              ChiseledBookShelfBlockEntity shelf, Direction side) {
        recordCapabilityProbe(ctx, caseName, shelf, side, true);
    }

    private static void recordCapabilityProbe(ScenarioContext ctx, String caseName,
                                              ChiseledBookShelfBlockEntity shelf, Direction side,
                                              boolean itemCap) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        try {
            if (itemCap) {
                LazyOptional<IItemHandler> opt = shelf.getCapability(ForgeCapabilities.ITEM_HANDLER, side);
                boolean present = opt.isPresent();
                out.addProperty("threw", false);
                out.addProperty("present", present);
                if (present) {
                    IItemHandler handler = opt.orElseThrow(IllegalStateException::new);
                    out.addProperty("slots", handler.getSlots());
                    out.addProperty("slot0Limit", handler.getSlotLimit(0));
                    out.addProperty("validBook", handler.isItemValid(0, new ItemStack(Items.BOOK)));
                    out.addProperty("validStick", handler.isItemValid(0, new ItemStack(Items.STICK)));
                }
            } else {
                boolean present = shelf.getCapability(ForgeCapabilities.ENERGY, side).isPresent();
                out.addProperty("threw", false);
                out.addProperty("present", present);
            }
        } catch (RuntimeException | LinkageError e) {
            out.addProperty("threw", true);
            out.addProperty("error", e.getClass().getName());
        }
        ctx.recordReturn("ChiseledBookShelfBlockEntity.itemHandler", out);
    }

    private static void recordInsertAndExtract(ScenarioContext ctx, ChiseledBookShelfBlockEntity shelf) {
        JsonObject out = new JsonObject();
        out.addProperty("case", "insert_extract_book");
        try {
            LazyOptional<IItemHandler> opt = shelf.getCapability(ForgeCapabilities.ITEM_HANDLER, null);
            out.addProperty("threw", false);
            out.addProperty("present", opt.isPresent());
            if (opt.isPresent()) {
                IItemHandler handler = opt.orElseThrow(IllegalStateException::new);
                ItemStack leftover = handler.insertItem(0, new ItemStack(Items.BOOK), false);
                out.add("insertLeftover", NbtJson.itemStack(leftover));
                out.add("slot0AfterInsert", NbtJson.itemStack(shelf.getItem(0)));
                ItemStack extracted = handler.extractItem(0, 1, false);
                out.add("extracted", NbtJson.itemStack(extracted));
                out.add("slot0AfterExtract", NbtJson.itemStack(shelf.getItem(0)));
            }
        } catch (RuntimeException | LinkageError e) {
            out.addProperty("threw", true);
            out.addProperty("error", e.getClass().getName());
        }
        ctx.recordReturn("ChiseledBookShelfBlockEntity.itemHandler", out);
    }
}
