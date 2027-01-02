package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1207: {@code net/minecraft/world/level/block/CampfireBlock#m_51248_} (isSmokeyPos).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/CampfireBlock.java.patch#1.1} (MC-201374):
 * queries {@code getCollisionShape} at {@code blockpos} (the block below) instead of {@code pos}.
 */
public final class Q1207Scenario implements QuestionScenario {
    private static final ResourceLocation POS_SENSITIVE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1207_pos_sensitive_block");
    private static final BlockPos TOP_POS = QuestionArena.ORIGIN.above(5);
    private static final BlockPos BELOW_2 = TOP_POS.below(2);

    @Override
    public String questionId() {
        return "Q1207";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block posSensitive = getOrRegisterPosSensitiveBlock();
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            BlockState litCampfire = Blocks.CAMPFIRE.defaultBlockState().setValue(BlockStateProperties.LIT, true);

            // Case 1: pos-sensitive block at BELOW_2 blocks smoke (returns full shape at BELOW_2, empty at TOP_POS).
            // With STONE at BELOW_3 and lit campfire at BELOW_4:
            // Forge sees full shape at BELOW_2, checks BELOW_3 (not campfire) -> false.
            // Reverted vanilla passes TOP_POS -> empty shape -> continues to BELOW_4 -> true.
            clearColumn(level);
            currentCase[0] = "pos_sensitive_blocker";
            level.setBlock(BELOW_2, posSensitive.defaultBlockState(), 3);
            level.setBlock(TOP_POS.below(3), Blocks.STONE.defaultBlockState(), 3);
            level.setBlock(TOP_POS.below(4), litCampfire, 3);
            record(ctx, currentCase[0], CampfireBlock.isSmokeyPos(level, TOP_POS));

            // Case 2: direct lit campfire at BELOW_2 -> true.
            clearColumn(level);
            currentCase[0] = "direct_campfire";
            level.setBlock(BELOW_2, litCampfire, 3);
            record(ctx, currentCase[0], CampfireBlock.isSmokeyPos(level, TOP_POS));

            // Case 3: no campfire below -> false.
            clearColumn(level);
            currentCase[0] = "no_campfire";
            record(ctx, currentCase[0], CampfireBlock.isSmokeyPos(level, TOP_POS));
        } finally {
            clearColumn(level);
        }
    }

    private static void clearColumn(ServerLevel level) {
        for (int i = 0; i <= 5; i++) {
            level.setBlock(TOP_POS.below(i), Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean smokey) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("smokey", smokey);
        ctx.recordReturn("CampfireBlock.isSmokeyPos", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterPosSensitiveBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(POS_SENSITIVE_ID);
        if (ForgeRegistries.BLOCKS.containsKey(POS_SENSITIVE_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public VoxelShape getCollisionShape(BlockState state, BlockGetter getter,
                                                    BlockPos pos, CollisionContext context) {
                    boolean isBelow2 = pos.equals(BELOW_2);
                    boolean isTop = pos.equals(TOP_POS);
                    TestHooks.emit("Q1207.getCollisionShape", "isBelow2", isBelow2, "isTop", isTop);
                    return isBelow2 ? Shapes.block() : Shapes.empty();
                }
            };
            blockReg.register(POS_SENSITIVE_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
