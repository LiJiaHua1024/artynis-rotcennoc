package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1237: {@code net/minecraft/world/level/block/FireBlock#m_221156_} (getIgniteOdds).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/FireBlock.java.patch#7.1}:
 * queries {@code blockstate.getFireSpreadSpeed(level, neighborPos, oppositeDir)} instead of
 * {@code FireBlock#getIgniteOdds(BlockState)}.
 */
public final class Q1237Scenario implements QuestionScenario {
    private static final ResourceLocation SPREAD_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1237_spread_block");
    private static final BlockPos FIRE_POS = QuestionArena.ORIGIN.above(1);
    private static final BlockPos SPREAD_POS = FIRE_POS.east(2);

    @Override
    public String questionId() {
        return "Q1237";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block spreadBlock = getOrRegisterSpreadBlock();
        GameRules.BooleanValue fireTickRule = level.getGameRules().getRule(GameRules.RULE_DOFIRETICK);
        boolean savedFireTick = fireTickRule.get();
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            fireTickRule.set(true, server);
            clearArea(level);

            // Case 1: custom block with getFireSpreadSpeed=10000 (not in vanilla fire map).
            currentCase[0] = "custom_fire_spread_speed";
            level.setBlock(FIRE_POS.below(), Blocks.NETHERRACK.defaultBlockState(), 3);
            level.setBlock(FIRE_POS, Blocks.FIRE.defaultBlockState(), 3);
            level.setBlock(SPREAD_POS, spreadBlock.defaultBlockState(), 3);
            level.getBlockState(FIRE_POS).tick(level, FIRE_POS, RandomSource.create(12345L));
            int fireCount = countFireAround(level);
            JsonObject out1 = new JsonObject();
            out1.addProperty("case", currentCase[0]);
            out1.addProperty("fireCount", fireCount);
            ctx.recordReturn("FireBlock.getIgniteOdds", out1);

            // Case 2: non-flammable stone only -> no spread.
            clearArea(level);
            currentCase[0] = "stone_only";
            level.setBlock(FIRE_POS.below(), Blocks.NETHERRACK.defaultBlockState(), 3);
            level.setBlock(FIRE_POS, Blocks.FIRE.defaultBlockState(), 3);
            level.setBlock(SPREAD_POS, Blocks.STONE.defaultBlockState(), 3);
            level.getBlockState(FIRE_POS).tick(level, FIRE_POS, RandomSource.create(12345L));
            JsonObject out2 = new JsonObject();
            out2.addProperty("case", currentCase[0]);
            out2.addProperty("fireCount", countFireAround(level));
            ctx.recordReturn("FireBlock.getIgniteOdds", out2);
        } finally {
            fireTickRule.set(savedFireTick, server);
            clearArea(level);
        }
    }

    private static int countFireAround(ServerLevel level) {
        int count = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 4; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (level.getBlockState(FIRE_POS.offset(dx, dy, dz)).is(Blocks.FIRE)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    private static void clearArea(ServerLevel level) {
        for (int dx = -2; dx <= 3; dx++) {
            for (int dy = -1; dy <= 4; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos p = FIRE_POS.offset(dx, dy, dz);
                    level.setBlock(p, Blocks.AIR.defaultBlockState(), 3);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterSpreadBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(SPREAD_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(SPREAD_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.OAK_PLANKS)) {
                @Override
                public int getFireSpreadSpeed(BlockState state, BlockGetter getter, BlockPos pos, Direction direction) {
                    TestHooks.emit("Q1237.getFireSpreadSpeed", "dir", direction.getName());
                    return 10000;
                }
            };
            blockReg.register(SPREAD_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
