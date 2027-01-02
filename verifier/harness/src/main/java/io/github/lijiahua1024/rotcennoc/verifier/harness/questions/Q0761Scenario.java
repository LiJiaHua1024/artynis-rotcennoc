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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0761: {@code net/minecraft/world/entity/LivingEntity#checkFallDamage}.
 *
 * <p>Covers {@code LivingEntity.java.patch#4.1}: calling {@code state.addLandingEffects(...)}
 * before spawning landing particles with {@code BlockParticleOption#setPos(pos)}.
 */
public final class Q0761Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0761_landing_effects_block");

    @Override
    public String questionId() {
        return "Q0761";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] hookCalls = new int[]{0};
        Block customBlock = getOrRegisterCustomBlock(hookCalls);
        BlockPos floorPos = QuestionArena.ORIGIN.below();
        BlockState prevFloor = level.getBlockState(floorPos);

        Zombie zombieCustom = EntityType.ZOMBIE.create(level);
        Zombie zombieStone = EntityType.ZOMBIE.create(level);
        if (zombieCustom == null || zombieStone == null) {
            throw new IllegalStateException("Failed to create zombie for Q0761");
        }

        try {
            level.setBlock(floorPos, customBlock.defaultBlockState(), 3);
            hookCalls[0] = 0;
            zombieCustom.setPos(floorPos.getX() + 0.5, floorPos.getY() + 1.0, floorPos.getZ() + 0.5);
            zombieCustom.fallDistance = 10.0F;
            zombieCustom.setOnGround(true);
            zombieCustom.move(MoverType.SELF, new Vec3(0.0, -0.5, 0.0));
            JsonObject customOut = new JsonObject();
            customOut.addProperty("case", "custom_landing_block");
            customOut.addProperty("hookCalled", hookCalls[0] > 0);
            customOut.addProperty("healthAfter", zombieCustom.getHealth());
            ctx.recordReturn("LivingEntity.checkFallDamage", customOut);

            level.setBlock(floorPos, Blocks.STONE.defaultBlockState(), 3);
            zombieStone.setPos(floorPos.getX() + 0.5, floorPos.getY() + 1.0, floorPos.getZ() + 0.5);
            zombieStone.fallDistance = 10.0F;
            zombieStone.setOnGround(true);
            zombieStone.move(MoverType.SELF, new Vec3(0.0, -0.5, 0.0));
            JsonObject stoneOut = new JsonObject();
            stoneOut.addProperty("case", "vanilla_stone_block");
            stoneOut.addProperty("healthAfter", zombieStone.getHealth());
            ctx.recordReturn("LivingEntity.checkFallDamage", stoneOut);
        } finally {
            level.setBlock(floorPos, prevFloor, 3);
            zombieCustom.discard();
            zombieStone.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomBlock(int[] hookCalls) {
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
                public boolean addLandingEffects(BlockState state1, ServerLevel level, BlockPos pos,
                                                 BlockState state2, LivingEntity entity, int numberOfParticles) {
                    hookCalls[0]++;
                    return true;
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
