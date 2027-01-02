package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.Optional;

/**
 * Q0751: {@code net/minecraft/world/entity/LivingEntity#m_6147_} (onClimbable).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#30.1}:
 * delegates climbable checks to {@code ForgeHooks.isLivingOnLadder} and records {@code lastClimbablePos}.
 */
public final class Q0751Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_LADDER_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0751_custom_ladder");
    private static final BlockPos TEST_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0751";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customLadder = getOrRegisterCustomLadder();
        level.setBlock(TEST_POS, Blocks.AIR.defaultBlockState(), 3);
        try {
            // Case 1: Pig inside custom Forge ladder block -> Forge true + lastClimbablePos set, vanilla false.
            runPigCase(ctx, level, "custom_ladder_pig", customLadder.defaultBlockState());

            // Case 2: Pig inside vanilla ladder -> true.
            runPigCase(ctx, level, "vanilla_ladder_pig", Blocks.LADDER.defaultBlockState());

            // Case 3: Pig in air -> false.
            runPigCase(ctx, level, "air_pig", Blocks.AIR.defaultBlockState());

            // Case 4: Spectator player inside custom ladder -> false.
            level.setBlock(TEST_POS, customLadder.defaultBlockState(), 3);
            ServerPlayer spectator = QuestionArena.createFakePlayer(
                    server, level, "Q0751Spectator", TEST_POS, GameType.SPECTATOR, ctx);
            record(ctx, "custom_ladder_spectator", spectator.onClimbable(), spectator.getLastClimbablePos());
        } finally {
            level.setBlock(TEST_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void runPigCase(ScenarioContext ctx, ServerLevel level, String caseName, BlockState state) {
        level.setBlock(TEST_POS, state, 3);
        Pig pig = new Pig(EntityType.PIG, level);
        try {
            pig.setPos(TEST_POS.getX() + 0.5D, TEST_POS.getY(), TEST_POS.getZ() + 0.5D);
            record(ctx, caseName, pig.onClimbable(), pig.getLastClimbablePos());
        } finally {
            pig.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean climbable, Optional<BlockPos> lastPos) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("onClimbable", climbable);
        out.addProperty("hasLastPos", lastPos.isPresent());
        if (lastPos.isPresent()) {
            out.add("lastPos", NbtJson.pos(lastPos.get()));
        }
        ctx.recordReturn("LivingEntity.onClimbable", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomLadder() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_LADDER_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_LADDER_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block ladder = new Block(BlockBehaviour.Properties.copy(Blocks.STONE).noCollission()) {
                @Override
                public boolean isLadder(BlockState state, LevelReader world, BlockPos pos, LivingEntity entity) {
                    return true;
                }
            };
            blockReg.register(CUSTOM_LADDER_ID, ladder);
            return ladder;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
