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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0952: {@code net/minecraft/world/entity/projectile/WitherSkull#m_7077_} (getBlockExplosionResistance).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/projectile/WitherSkull.java.patch#1.1}:
 * checking {@code state.canEntityDestroy(level, pos, this)} instead of {@code WitherBoss.canDestroy(state)}.
 */
public final class Q0952Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0952_wither_proof_block");
    private static final UUID SKULL_UUID = UUID.fromString("00000000-0000-4000-8000-000000000952");

    @Override
    public String questionId() {
        return "Q0952";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customProof = getOrRegisterWitherProofBlock();
        WitherSkull skull = new WitherSkull(EntityType.WITHER_SKULL, level);
        skull.setUUID(SKULL_UUID);
        try {
            skull.setDangerous(true);
            recordCase(level, ctx, skull, "dangerous_custom_proof", customProof.defaultBlockState());
            recordCase(level, ctx, skull, "dangerous_stone", Blocks.STONE.defaultBlockState());

            skull.setDangerous(false);
            recordCase(level, ctx, skull, "normal_stone", Blocks.STONE.defaultBlockState());
        } finally {
            skull.discard();
        }
    }

    private static void recordCase(ServerLevel level, ScenarioContext ctx, WitherSkull skull,
                                   String caseName, BlockState state) {
        float res = skull.getBlockExplosionResistance(
                null, level, QuestionArena.ORIGIN, state, Fluids.EMPTY.defaultFluidState(), 10.0F);
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("resistance", NbtJson.f(res));
        ctx.recordReturn("WitherSkull.getBlockExplosionResistance", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterWitherProofBlock() {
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
                public boolean canEntityDestroy(BlockState state, BlockGetter level, BlockPos pos, Entity entity) {
                    return false;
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
