package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DropperBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.items.IItemHandler;

import java.util.List;

/**
 * Q1228: {@code net/minecraft/world/level/block/DropperBlock#m_5824_} (dispenseFrom).
 *
 * <p>Covers {@code DropperBlock.java.patch#1.1}: gating vanilla transfer with
 * {@code VanillaInventoryCodeHooks.dropperInsertHook(...)}.
 */
public final class Q1228Scenario implements QuestionScenario {
    private static final BlockPos DROPPER_POS = QuestionArena.ORIGIN;
    private static final BlockPos TARGET_POS = DROPPER_POS.east();

    @Override
    public String questionId() {
        return "Q1228";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        try {
            clearArena(level);

            BlockState dropperState = Blocks.DROPPER.defaultBlockState().setValue(DropperBlock.FACING, Direction.EAST);
            level.setBlock(DROPPER_POS, dropperState, Block.UPDATE_CLIENTS);
            level.setBlock(TARGET_POS, TestMod.TEST_ITEM_HANDLER_BLOCK.get().defaultBlockState(), Block.UPDATE_CLIENTS);

            BlockEntity dropperBe = level.getBlockEntity(DROPPER_POS);
            if (!(dropperBe instanceof DispenserBlockEntity dispenser)) {
                throw new IllegalStateException("Expected DispenserBlockEntity at dropper position");
            }
            dispenser.setItem(0, new ItemStack(Items.APPLE, 3));

            // On Forge, dropperInsertHook inserts into TestItemHandlerBlockEntity's IItemHandler capability.
            // On revert, vanilla sees no Container and drops an ItemEntity into the world.
            BlockState triggered = dropperState.setValue(DropperBlock.TRIGGERED, true);
            level.setBlock(DROPPER_POS, triggered, Block.UPDATE_CLIENTS);
            triggered.tick(level, DROPPER_POS, level.random);

            int remainingInDropper = dispenser.getItem(0).getCount();
            int insertedInHandler = 0;
            BlockEntity targetBe = level.getBlockEntity(TARGET_POS);
            if (targetBe != null) {
                IItemHandler handler = targetBe.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.WEST).resolve().orElse(null);
                if (handler != null) {
                    for (int s = 0; s < handler.getSlots(); s++) {
                        insertedInHandler += handler.getStackInSlot(s).getCount();
                    }
                }
            }
            List<ItemEntity> dropped = level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX);

            JsonObject out = new JsonObject();
            out.addProperty("remainingInDropper", remainingInDropper);
            out.addProperty("insertedInHandler", insertedInHandler);
            out.addProperty("droppedItemEntities", dropped.size());
            ctx.recordReturn("DropperBlock.dispenseFrom", out);
        } finally {
            clearArena(level);
        }
    }

    private static void clearArena(ServerLevel level) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
        level.removeBlockEntity(DROPPER_POS);
        level.removeBlockEntity(TARGET_POS);
        level.setBlock(DROPPER_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
    }
}
