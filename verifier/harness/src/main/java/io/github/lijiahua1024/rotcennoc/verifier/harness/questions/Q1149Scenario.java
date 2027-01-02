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
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.Optional;

/**
 * Q1149: {@code net/minecraft/world/level/ExplosionDamageCalculator#m_6617_} (getBlockExplosionResistance).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/ExplosionDamageCalculator.java.patch#1.1}:
 * using context-sensitive {@code BlockState#getExplosionResistance} and {@code FluidState#getExplosionResistance}.
 */
public final class Q1149Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1149_custom_resistance_block");

    @Override
    public String questionId() {
        return "Q1149";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block custom = getOrRegisterCustomBlock();
        ExplosionDamageCalculator calc = new ExplosionDamageCalculator();

        Optional<Float> customRes = calc.getBlockExplosionResistance(
                null, level, QuestionArena.ORIGIN, custom.defaultBlockState(), Fluids.EMPTY.defaultFluidState());
        Optional<Float> airRes = calc.getBlockExplosionResistance(
                null, level, QuestionArena.ORIGIN, Blocks.AIR.defaultBlockState(), Fluids.EMPTY.defaultFluidState());

        JsonObject out = new JsonObject();
        out.addProperty("customPresent", customRes.isPresent());
        customRes.ifPresent(v -> out.addProperty("customValue", NbtJson.f(v)));
        out.addProperty("airPresent", airRes.isPresent());
        ctx.recordReturn("ExplosionDamageCalculator.getBlockExplosionResistance", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public float getExplosionResistance(BlockState state, BlockGetter level, BlockPos pos, Explosion explosion) {
                    return 99.0F;
                }
            };
            blockReg.register(CUSTOM_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
