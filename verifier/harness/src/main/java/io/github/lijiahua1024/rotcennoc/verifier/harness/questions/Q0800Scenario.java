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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.RemoveBlockGoal;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0800: {@code net/minecraft/world/entity/ai/goal/RemoveBlockGoal#m_6465_} (isValidTarget).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ai/goal/RemoveBlockGoal.java.patch#2.1}:
 * {@code if (!chunk.getBlockState(pos).canEntityDestroy(level, pos, this.removerMob)) return false;}.
 */
public final class Q0800Scenario implements QuestionScenario {
    private static final ResourceLocation UNDESTROYABLE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0800_undestroyable");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    private static final class ExposedGoal extends RemoveBlockGoal {
        ExposedGoal(Block target, PathfinderMob mob) {
            super(target, mob, 1.0D, 3);
        }

        boolean callIsValidTarget(LevelReader level, BlockPos pos) {
            return super.isValidTarget(level, pos);
        }
    }

    @Override
    public String questionId() {
        return "Q0800";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Block protectedBlock = getOrRegisterUndestroyable();
        Zombie zombie = new Zombie(EntityType.ZOMBIE, level);
        try {
            // Case 1 (taken branch): block denies canEntityDestroy -> Forge returns false, vanilla returns true.
            level.setBlock(TARGET_POS, protectedBlock.defaultBlockState(), 3);
            ExposedGoal protectedGoal = new ExposedGoal(protectedBlock, zombie);
            record(ctx, "undestroyable_block", protectedGoal.callIsValidTarget(level, TARGET_POS));

            // Case 2 (notTaken branch): normal stone target with clear space above -> true.
            level.setBlock(TARGET_POS, Blocks.STONE.defaultBlockState(), 3);
            ExposedGoal stoneGoal = new ExposedGoal(Blocks.STONE, zombie);
            record(ctx, "vanilla_stone_valid", stoneGoal.callIsValidTarget(level, TARGET_POS));

            // Case 3: space above blocked -> false.
            level.setBlock(TARGET_POS.above(), Blocks.STONE.defaultBlockState(), 3);
            record(ctx, "blocked_above", stoneGoal.callIsValidTarget(level, TARGET_POS));

            // Case 4: unloaded chunk -> false.
            record(ctx, "unloaded_chunk", stoneGoal.callIsValidTarget(level, new BlockPos(100000, 100, 100000)));
        } finally {
            zombie.discard();
            level.setBlock(TARGET_POS.above(), Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
            QuestionArena.clearArena(level);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean valid) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("valid", valid);
        ctx.recordReturn("RemoveBlockGoal.isValidTarget", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterUndestroyable() {
        Block existing = ForgeRegistries.BLOCKS.getValue(UNDESTROYABLE_ID);
        if (ForgeRegistries.BLOCKS.containsKey(UNDESTROYABLE_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean canEntityDestroy(BlockState state, BlockGetter level, BlockPos pos, Entity entity) {
                    return false;
                }
            };
            blockReg.register(UNDESTROYABLE_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
