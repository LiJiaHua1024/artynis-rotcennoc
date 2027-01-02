package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1323: {@code net/minecraft/world/level/block/state/BlockBehaviour#m_213646_} (spawnAfterBreak).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/state/BlockBehaviour.java.patch#3.2}:
 * {@code if (dropExperience) ForgeHooks.dropXpForBlock(state, level, pos, tool);}.
 */
public final class Q1323Scenario implements QuestionScenario {
    private static final ResourceLocation XP_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1323_xp_block");
    private static final BlockPos TEST_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1323";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block xpBlock = getOrRegisterXpBlock();
        clearOrbs(level);
        try {
            // Case 1: dropExperience=true -> Forge spawns XP orb(s) totaling 7, reverted vanilla spawns none.
            runCase(ctx, level, "drop_xp_true", xpBlock.defaultBlockState(), true);

            // Case 2: dropExperience=false -> spawns no XP orbs.
            runCase(ctx, level, "drop_xp_false", xpBlock.defaultBlockState(), false);
        } finally {
            clearOrbs(level);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String caseName,
                                BlockState state, boolean dropExperience) {
        clearOrbs(level);
        state.getBlock().spawnAfterBreak(state, level, TEST_POS, new ItemStack(Items.IRON_PICKAXE), dropExperience);
        List<ExperienceOrb> orbs = level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX);
        int totalXp = 0;
        for (ExperienceOrb orb : orbs) {
            totalXp += orb.getValue();
            orb.discard();
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("orbCount", orbs.size());
        out.addProperty("totalXp", totalXp);
        ctx.recordReturn("BlockBehaviour.spawnAfterBreak", out);
    }

    private static void clearOrbs(ServerLevel level) {
        for (ExperienceOrb orb : level.getEntitiesOfClass(ExperienceOrb.class, QuestionArena.ARENA_BOX)) {
            orb.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterXpBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(XP_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(XP_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public int getExpDrop(BlockState state, LevelReader world, RandomSource random,
                                      BlockPos pos, int fortune, int silkTouch) {
                    return 7;
                }
            };
            blockReg.register(XP_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
