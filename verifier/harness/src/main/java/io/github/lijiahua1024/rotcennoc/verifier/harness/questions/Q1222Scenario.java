package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DetectorRailBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q1222: {@code net/minecraft/world/level/block/DetectorRailBlock#<init>}.
 *
 * <p>Covers {@code DetectorRailBlock.java.patch#1.1}: delegating default state setup in the
 * constructor to overridable {@code registerDefaultState()}.
 */
public final class Q1222Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1222_detector_rail");

    @Override
    public String questionId() {
        return "Q1222";
    }

    @Override
    @SuppressWarnings("unchecked")
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] hookCalls = new int[]{0};
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        DetectorRailBlock custom;
        try {
            custom = new DetectorRailBlock(BlockBehaviour.Properties.copy(Blocks.DETECTOR_RAIL)) {
                @Override
                protected void registerDefaultState() {
                    hookCalls[0]++;
                    super.registerDefaultState();
                }
            };
            blockReg.register(CUSTOM_ID, custom);
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }

        JsonObject out = new JsonObject();
        out.addProperty("hookCalls", hookCalls[0]);
        out.addProperty("defaultPowered", custom.defaultBlockState().getValue(DetectorRailBlock.POWERED));
        ctx.recordReturn("DetectorRailBlock.<init>", out);
    }
}
