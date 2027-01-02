package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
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
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.camel.Camel;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Q0833: {@code net/minecraft/world/entity/animal/camel/Camel#playStepSound}.
 *
 * <p>Covers {@code Camel.java.patch#1.1}: calling
 * {@code state.getSoundType(level(), pos, this)} instead of {@code state.getSoundType()}.
 */
public final class Q0833Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SAND_SOUND_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0833_sand_sound_block");

    @Override
    public String questionId() {
        return "Q0833";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customBlock = getOrRegisterCustomBlock();
        BlockPos origin = QuestionArena.ORIGIN;
        try {
            runCase(ctx, level, origin, "custom_sand_sound_for_camel", customBlock);
            runCase(ctx, level, origin, "vanilla_stone", Blocks.STONE);
            runCase(ctx, level, origin, "vanilla_sand", Blocks.SAND);
        } finally {
            for (int dx = -2; dx <= 3; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    level.setBlock(origin.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 3);
                }
            }
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, BlockPos origin,
                                String caseName, Block floorBlock) {
        for (int dx = -2; dx <= 3; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlock(origin.offset(dx, -1, dz), floorBlock.defaultBlockState(), 3);
            }
        }
        List<String> sounds = new ArrayList<>();
        Camel camel = new Camel(EntityType.CAMEL, level) {
            @Override
            public void playSound(SoundEvent sound, float volume, float pitch) {
                sounds.add(sound.getLocation().toString());
            }

            @Override
            public void playAmbientSound() {
                BlockPos below = origin.below();
                this.playStepSound(below, level.getBlockState(below));
            }
        };
        try {
            camel.setPos(origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5);
            camel.playAmbientSound();
            JsonArray arr = new JsonArray();
            for (String s : sounds) {
                arr.add(s);
            }
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.add("sounds", arr);
            ctx.recordReturn("Camel.playStepSound", out);
        } finally {
            camel.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_SAND_SOUND_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_SAND_SOUND_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public SoundType getSoundType(BlockState state, LevelReader level, BlockPos pos, Entity entity) {
                    return entity instanceof Camel ? SoundType.SAND : SoundType.STONE;
                }
            };
            blockReg.register(CUSTOM_SAND_SOUND_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
