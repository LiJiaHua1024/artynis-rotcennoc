package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * Q1200: {@code net/minecraft/world/level/block/Block#m_6240_} (playerDestroy).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/Block.java.patch#7.1}:
 * calling {@code dropResources(..., false)} so XP is not spawned inside {@code playerDestroy}.
 */
public final class Q1200Scenario implements QuestionScenario {
    private static final BlockPos ORE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1200";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1200Player", ORE_POS.south(), GameType.SURVIVAL, ctx);
        BlockState oreState = Blocks.EMERALD_ORE.defaultBlockState();
        level.setBlock(ORE_POS, oreState, Block.UPDATE_CLIENTS);
        try {
            Blocks.EMERALD_ORE.playerDestroy(level, player, ORE_POS, oreState, null, new ItemStack(Items.IRON_PICKAXE));
            List<ExperienceOrb> orbsAfterDestroy = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX);
            List<ItemEntity> itemsAfterDestroy = level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX);

            // Also call dropResources with dropXp=true to cover branch#0 taken in Block.dropResources.
            Block.dropResources(oreState, level, ORE_POS, null, player, new ItemStack(Items.IRON_PICKAXE), true);
            List<ExperienceOrb> orbsAfterDropTrue = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX);

            JsonObject out = new JsonObject();
            out.addProperty("droppedXp", !orbsAfterDestroy.isEmpty());
            out.addProperty("droppedItem", !itemsAfterDestroy.isEmpty());
            out.addProperty("droppedXpWhenTrue", !orbsAfterDropTrue.isEmpty());
            ctx.recordReturn("Block.playerDestroy", out);
        } finally {
            for (Entity e : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
                e.discard();
            }
            for (Entity e : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                e.discard();
            }
            level.setBlock(ORE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            player.discard();
        }
    }
}
