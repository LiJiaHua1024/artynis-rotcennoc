package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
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

/**
 * Q1285: {@code net/minecraft/world/level/block/TntBlock#m_6807_} (onPlace).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/TntBlock.java.patch#1.2}:
 * calling {@code onCaughtFire(...)} instead of static {@code TntBlock.explode(...)}.
 */
public final class Q1285Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_TNT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1285_custom_tnt");
    private static final BlockPos TNT_POS = QuestionArena.ORIGIN;
    private static final BlockPos POWER_POS = TNT_POS.west();
    private static final BlockPos MARKER_POS = TNT_POS.above();

    @Override
    public String questionId() {
        return "Q1285";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customTnt = getOrRegisterCustomTnt();
        try {
            // Case 1: powered placement triggers onCaughtFire override (places GOLD_BLOCK at MARKER_POS).
            level.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(POWER_POS, Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
            level.setBlock(TNT_POS, customTnt.defaultBlockState(), 2);
            clearPrimed(level);
            customTnt.onPlace(customTnt.defaultBlockState(), level, TNT_POS, Blocks.AIR.defaultBlockState(), false);
            record(ctx, "powered_new", level.getBlockState(MARKER_POS).is(Blocks.GOLD_BLOCK),
                    level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX).size());
            clearPrimed(level);

            // Case 2: unpowered.
            level.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(POWER_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TNT_POS, customTnt.defaultBlockState(), 2);
            customTnt.onPlace(customTnt.defaultBlockState(), level, TNT_POS, Blocks.AIR.defaultBlockState(), false);
            record(ctx, "unpowered", level.getBlockState(MARKER_POS).is(Blocks.GOLD_BLOCK),
                    level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX).size());

            // Case 3: old state is same block.
            level.setBlock(POWER_POS, Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
            customTnt.onPlace(customTnt.defaultBlockState(), level, TNT_POS, customTnt.defaultBlockState(), false);
            record(ctx, "same_block", level.getBlockState(MARKER_POS).is(Blocks.GOLD_BLOCK),
                    level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX).size());

            // Case 4: vanilla TNT powered placement covers TntBlock#onCaughtFire base implementation.
            level.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(POWER_POS, Blocks.REDSTONE_BLOCK.defaultBlockState(), 3);
            level.setBlock(TNT_POS, Blocks.TNT.defaultBlockState(), 2);
            clearPrimed(level);
            Blocks.TNT.onPlace(Blocks.TNT.defaultBlockState(), level, TNT_POS, Blocks.AIR.defaultBlockState(), false);
            record(ctx, "vanilla_powered", level.getBlockState(MARKER_POS).is(Blocks.GOLD_BLOCK),
                    level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX).size());
            clearPrimed(level);
        } finally {
            clearPrimed(level);
            level.setBlock(MARKER_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(POWER_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(TNT_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void clearPrimed(ServerLevel level) {
        for (PrimedTnt tnt : level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX)) {
            tnt.discard();
        }
    }

    private static void record(ScenarioContext ctx, String caseName, boolean markerPlaced, int primedCount) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("markerPlaced", markerPlaced);
        out.addProperty("primedCount", primedCount);
        ctx.recordReturn("TntBlock.onPlace", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomTnt() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_TNT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_TNT_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<Block> builtinBlocks = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new TntBlock(BlockBehaviour.Properties.copy(Blocks.TNT)) {
                @Override
                public void onCaughtFire(BlockState state, Level world, BlockPos pos,
                                         Direction face, LivingEntity igniter) {
                    world.setBlock(pos.above(), Blocks.GOLD_BLOCK.defaultBlockState(), 3);
                }
            };
            Registry.register(builtinBlocks, CUSTOM_TNT_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
