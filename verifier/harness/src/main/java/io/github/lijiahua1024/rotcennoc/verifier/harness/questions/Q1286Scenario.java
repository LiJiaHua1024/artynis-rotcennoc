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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1286: {@code net/minecraft/world/level/block/TntBlock#m_6861_} (neighborChanged).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/TntBlock.java.patch#2.1}:
 * {@code onCaughtFire(state, level, pos, null, null);} replacing direct {@code explode(level, pos);}.
 */
public final class Q1286Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_TNT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1286_custom_tnt");
    private static final BlockPos TNT_POS = QuestionArena.ORIGIN;
    private static final BlockPos SIGNAL_POS = QuestionArena.ORIGIN.east();

    @Override
    public String questionId() {
        return "Q1286";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        TntBlock customTnt = getOrRegisterCustomTnt();
        cleanup(level);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            // Case 1: unpowered neighborChanged -> neither onCaughtFire nor explode triggers.
            currentCase[0] = "unpowered_neighbor";
            level.setBlock(TNT_POS, customTnt.defaultBlockState(), 3);
            customTnt.neighborChanged(level.getBlockState(TNT_POS), level, TNT_POS, Blocks.STONE, SIGNAL_POS, false);
            recordState(ctx, currentCase[0], level);

            // Case 2: powered neighborChanged -> Forge calls onCaughtFire; reverted vanilla skips it.
            currentCase[0] = "powered_neighbor";
            level.setBlock(SIGNAL_POS, Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
            recordState(ctx, currentCase[0], level);
        } finally {
            cleanup(level);
        }
    }

    private static void recordState(ScenarioContext ctx, String caseName, ServerLevel level) {
        List<PrimedTnt> primed = level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("tntAir", level.getBlockState(TNT_POS).isAir());
        out.addProperty("primedCount", primed.size());
        ctx.recordReturn("TntBlock.neighborChanged", out);
        for (PrimedTnt tnt : primed) {
            tnt.discard();
        }
    }

    private static void cleanup(ServerLevel level) {
        for (PrimedTnt tnt : level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX)) {
            tnt.discard();
        }
        level.setBlock(SIGNAL_POS, Blocks.AIR.defaultBlockState(), 3);
        level.setBlock(TNT_POS, Blocks.AIR.defaultBlockState(), 3);
    }

    @SuppressWarnings("unchecked")
    private static TntBlock getOrRegisterCustomTnt() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_TNT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_TNT_ID) && existing instanceof TntBlock tnt) {
            return tnt;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            TntBlock custom = new TntBlock(BlockBehaviour.Properties.copy(Blocks.TNT)) {
                @Override
                public void onCaughtFire(BlockState state, Level world, BlockPos pos, Direction face, LivingEntity igniter) {
                    TestHooks.emit(
                            "Q1286.onCaughtFire",
                            "faceNull", face == null,
                            "igniterNull", igniter == null,
                            "x", pos.getX(),
                            "y", pos.getY(),
                            "z", pos.getZ()
                    );
                    super.onCaughtFire(state, world, pos, face, igniter);
                }
            };
            blockReg.register(CUSTOM_TNT_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
