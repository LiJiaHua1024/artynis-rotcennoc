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
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1148: {@code net/minecraft/world/level/Explosion#m_46075_} (finalizeExplosion).
 *
 * <p>Covers both Forge edits in {@code patches/net/minecraft/world/level/Explosion.java.patch}:
 * <ul>
 *   <li>#4.1: {@code blockstate.canDropFromExplosion(level, pos, this)}</li>
 *   <li>#5.1: {@code blockstate.onBlockExploded(level, pos, this)}</li>
 * </ul>
 */
public final class Q1148Scenario implements QuestionScenario {
    private static final ResourceLocation NO_DROP_ID = new ResourceLocation(TestMod.MOD_ID, "q1148_no_drop_block");
    private static final ResourceLocation CUSTOM_EXPLODE_ID = new ResourceLocation(TestMod.MOD_ID, "q1148_custom_explode_block");
    private static final BlockPos NO_DROP_POS = QuestionArena.ORIGIN;
    private static final BlockPos CUSTOM_POS = QuestionArena.ORIGIN.east();
    private static final BlockPos AIR_POS = QuestionArena.ORIGIN.west();

    @Override
    public String questionId() {
        return "Q1148";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block noDrop = getOrRegisterNoDropBlock();
        Block customExplode = getOrRegisterCustomExplodeBlock();
        clearEntities(level);

        try {
            level.setBlock(NO_DROP_POS, noDrop.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(CUSTOM_POS, customExplode.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(AIR_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);

            Explosion explosion = new Explosion(
                    level, null,
                    NO_DROP_POS.getX() + 0.5, NO_DROP_POS.getY() + 0.5, NO_DROP_POS.getZ() + 0.5,
                    2.0F, List.of(NO_DROP_POS, CUSTOM_POS, AIR_POS));
            explosion.finalizeExplosion(false);

            int diamondDrops = 0;
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                if (item.getItem().is(Items.DIAMOND)) {
                    diamondDrops += item.getItem().getCount();
                }
            }

            JsonObject out = new JsonObject();
            out.addProperty("diamondDrops", diamondDrops);
            out.addProperty("customPosBlock",
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(CUSTOM_POS).getBlock()).toString());
            out.addProperty("noDropPosBlock",
                    BuiltInRegistries.BLOCK.getKey(level.getBlockState(NO_DROP_POS).getBlock()).toString());
            ctx.recordReturn("Explosion.finalizeExplosion", out);
        } finally {
            clearEntities(level);
            level.setBlock(NO_DROP_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(CUSTOM_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(AIR_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void clearEntities(ServerLevel level) {
        for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
            item.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterNoDropBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(NO_DROP_ID);
        if (ForgeRegistries.BLOCKS.containsKey(NO_DROP_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public boolean dropFromExplosion(Explosion explosion) {
                    return true;
                }

                @Override
                public boolean canDropFromExplosion(BlockState state, BlockGetter level, BlockPos pos, Explosion explosion) {
                    return false;
                }

                @Override
                public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
                    return List.of(new ItemStack(Items.DIAMOND));
                }
            };
            blockReg.register(NO_DROP_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomExplodeBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_EXPLODE_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_EXPLODE_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public void onBlockExploded(BlockState state, Level level, BlockPos pos, Explosion explosion) {
                    level.setBlock(pos, Blocks.GLASS.defaultBlockState(), Block.UPDATE_CLIENTS);
                }
            };
            blockReg.register(CUSTOM_EXPLODE_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
