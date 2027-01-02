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
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0710: {@code net/minecraft/world/entity/ExperienceOrb#m_8119_} (tick).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/ExperienceOrb.java.patch#1.1}:
 * using context-sensitive {@code BlockState#getFriction(LevelReader, BlockPos, Entity)}.
 */
public final class Q0710Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0710_custom_friction_block");
    private static final UUID ORB_UUID = UUID.fromString("00000000-0000-4000-8000-000000000710");
    private static final BlockPos GROUND_POS = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q0710";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customBlock = getOrRegisterCustomFrictionBlock();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(GROUND_POS.offset(dx, 0, dz), customBlock.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        ExperienceOrb orb = new ExperienceOrb(
                level, GROUND_POS.getX() + 0.5, GROUND_POS.getY() + 1.0, GROUND_POS.getZ() + 0.5, 1);
        orb.setUUID(ORB_UUID);
        orb.setOnGround(true);
        orb.setDeltaMovement(1.0, 0.0, 0.0);
        try {
            orb.tick();
            JsonObject out = new JsonObject();
            out.addProperty("motionX", NbtJson.d(orb.getDeltaMovement().x));
            out.addProperty("motionZ", NbtJson.d(orb.getDeltaMovement().z));
            ctx.recordReturn("ExperienceOrb.tick", out);
        } finally {
            orb.discard();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    level.setBlock(GROUND_POS.offset(dx, 0, dz), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomFrictionBlock() {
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
                public float getFriction(BlockState state, LevelReader level, BlockPos pos, Entity entity) {
                    return 0.2F;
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
