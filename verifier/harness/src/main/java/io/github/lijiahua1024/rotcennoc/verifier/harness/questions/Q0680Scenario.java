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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0680: {@code net/minecraft/world/entity/Entity#m_20076_} (spawnSprintParticle).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#16.2} ({@code addRunningEffects})
 * and {@code #17.1} ({@code BlockParticleOption#setPos}).
 */
public final class Q0680Scenario implements QuestionScenario {
    private static final ResourceLocation RUN_TRUE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0680_running_effects_true");
    private static final ResourceLocation RUN_FALSE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0680_running_effects_false");
    private static final BlockPos FLOOR_POS = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q0680";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block runTrue = getOrRegisterBlock(RUN_TRUE_ID, true);
        Block runFalse = getOrRegisterBlock(RUN_FALSE_ID, false);
        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            runCase(ctx, level, currentCase, "running_effects_true", runTrue);
            runCase(ctx, level, currentCase, "running_effects_false", runFalse);
        } finally {
            level.setBlock(FLOOR_POS, Blocks.STONE.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, String[] currentCase,
                                String caseName, Block floor) {
        currentCase[0] = caseName;
        level.setBlock(FLOOR_POS, floor.defaultBlockState(), 3);
        TestablePig pig = new TestablePig(level);
        try {
            pig.setPos(FLOOR_POS.getX() + 0.5D, FLOOR_POS.getY() + 1.0D, FLOOR_POS.getZ() + 0.5D);
            pig.setOnGround(true);
            pig.callSpawnSprintParticle();
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("done", true);
            ctx.recordReturn("Entity.spawnSprintParticle", out);
        } finally {
            pig.discard();
        }
    }

    private static final class TestablePig extends Pig {
        TestablePig(ServerLevel level) {
            super(EntityType.PIG, level);
        }

        void callSpawnSprintParticle() {
            this.spawnSprintParticle();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterBlock(ResourceLocation id, boolean handled) {
        Block existing = ForgeRegistries.BLOCKS.getValue(id);
        if (ForgeRegistries.BLOCKS.containsKey(id) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = handled
                    ? new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                        @Override
                        public boolean addRunningEffects(BlockState state, Level world, BlockPos pos, Entity entity) {
                            TestHooks.emit("Q0680.addRunningEffects", "handled", true);
                            return true;
                        }
                    }
                    : new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                        @Override
                        public boolean addRunningEffects(BlockState state, Level world, BlockPos pos, Entity entity) {
                            TestHooks.emit("Q0680.addRunningEffects", "handled", false);
                            return false;
                        }
                    };
            blockReg.register(id, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
