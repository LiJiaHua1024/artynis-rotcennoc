package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;

/**
 * Q1239: {@code net/minecraft/world/level/block/FireBlock#m_53470_} (getStateForPlacement).
 *
 * <p>Covers {@code FireBlock.java.patch#1.1} and {@code #1.2}: using side-sensitive
 * {@code canCatchFire(level, pos, face)} instead of {@code canBurn(state)}.
 */
public final class Q1239Scenario implements QuestionScenario {
    private static final ResourceLocation FLAMMABLE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1239_side_flammable_block");
    private static final ResourceLocation PROBE_FIRE_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1239_probe_fire");
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1239";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block flammable = getOrRegisterFlammableBlock();
        ProbeFireBlock fire = getOrRegisterProbeFire();

        try {
            // Case 1 (#1.1): block at POS itself is flammable on UP (fireSpreadSpeed=0 in vanilla map),
            // below is AIR, north is flammable -> Forge returns default fire (north=false), vanilla sets north=true?
            // Actually vanilla has fireSpreadSpeed=0 on custom block, so put OAK_PLANKS at north too!
            clearArea(level);
            level.setBlock(POS, flammable.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(POS.north(), Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_CLIENTS);
            recordState(ctx, "pos_self_flammable", fire.query(level, POS));

            // Case 2 (#1.2): POS is AIR, below is AIR, north is custom flammable block (only flammable via isFlammable hook).
            clearArea(level);
            level.setBlock(POS.north(), flammable.defaultBlockState(), Block.UPDATE_CLIENTS);
            recordState(ctx, "north_custom_flammable", fire.query(level, POS));

            // Case 3: below is STONE (sturdy -> #1.1 second condition false branch).
            clearArea(level);
            level.setBlock(POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            recordState(ctx, "below_stone", fire.query(level, POS));
        } finally {
            clearArea(level);
            level.setBlock(POS.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void clearArea(ServerLevel level) {
        level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        for (Direction d : Direction.values()) {
            level.setBlock(POS.relative(d), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void recordState(ScenarioContext ctx, String caseName, BlockState state) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("north", state.getValue(FireBlock.NORTH));
        out.addProperty("south", state.getValue(FireBlock.SOUTH));
        out.addProperty("east", state.getValue(FireBlock.EAST));
        out.addProperty("west", state.getValue(FireBlock.WEST));
        out.addProperty("up", state.getValue(FireBlock.UP));
        ctx.recordReturn("FireBlock.getStateForPlacement", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterFlammableBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(FLAMMABLE_ID);
        if (ForgeRegistries.BLOCKS.containsKey(FLAMMABLE_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block b = new Block(BlockBehaviour.Properties.copy(Blocks.GLASS)) {
                @Override
                public boolean isFlammable(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
                    return direction == Direction.UP || direction == Direction.SOUTH;
                }
            };
            blockReg.register(FLAMMABLE_ID, b);
            return b;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static ProbeFireBlock getOrRegisterProbeFire() {
        Block existing = ForgeRegistries.BLOCKS.getValue(PROBE_FIRE_ID);
        if (ForgeRegistries.BLOCKS.containsKey(PROBE_FIRE_ID) && existing instanceof ProbeFireBlock probe) {
            return probe;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            ProbeFireBlock probe = new ProbeFireBlock();
            blockReg.register(PROBE_FIRE_ID, probe);
            return probe;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class ProbeFireBlock extends FireBlock {
        ProbeFireBlock() {
            super(BlockBehaviour.Properties.copy(Blocks.FIRE));
        }

        BlockState query(BlockGetter level, BlockPos pos) {
            return this.getStateForPlacement(level, pos);
        }
    }
}
