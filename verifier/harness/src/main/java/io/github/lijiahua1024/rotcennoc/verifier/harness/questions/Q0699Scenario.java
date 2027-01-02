package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * Q0699: {@code net/minecraft/world/entity/Entity#m_7355_} (playStepSound).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Entity.java.patch#12.4}:
 * calling {@code state.getSoundType(level, pos, this)} instead of {@code state.getSoundType()}.
 */
public final class Q0699Scenario implements QuestionScenario {
    private static final ResourceLocation SOUND_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0699_sound_block");

    @Override
    public String questionId() {
        return "Q0699";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block soundBlock = getOrRegisterSoundBlock();
        // Subclass Entity directly so Pig#playStepSound does not bypass Entity#m_7355_.
        var entity = new Entity(EntityType.PIG, level) {
            @Override
            protected void defineSynchedData() {
            }

            @Override
            protected void readAdditionalSaveData(CompoundTag tag) {
            }

            @Override
            protected void addAdditionalSaveData(CompoundTag tag) {
            }

            @Override
            public void playStepSound(BlockPos pos, BlockState state) {
                super.playStepSound(pos, state);
            }
        };
        entity.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        List<String> sounds = new ArrayList<>();
        final boolean[] capturing = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayLevelSoundEvent.AtEntity event) -> {
                if (capturing[0] && event.getEntity() == entity && event.getSound() != null) {
                    sounds.add(event.getSound().value().getLocation().toString());
                }
            });
            events.on((PlayLevelSoundEvent.AtPosition event) -> {
                if (capturing[0] && event.getSound() != null) {
                    sounds.add(event.getSound().value().getLocation().toString());
                }
            });
            BlockPos floor = QuestionArena.ORIGIN.below();
            level.setBlock(floor, soundBlock.defaultBlockState(), 2);
            capturing[0] = true;
            entity.playStepSound(floor, soundBlock.defaultBlockState());
            capturing[0] = false;
            JsonArray arr = new JsonArray();
            for (String s : sounds) {
                arr.add(s);
            }
            JsonObject out = new JsonObject();
            out.add("sounds", arr);
            ctx.recordReturn("Entity.playStepSound", out);
        } finally {
            capturing[0] = false;
            level.setBlock(QuestionArena.ORIGIN.below(), Blocks.STONE.defaultBlockState(), 3);
            entity.discard();
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterSoundBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(SOUND_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(SOUND_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<Block> builtinBlocks = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE).sound(SoundType.STONE)) {
                @Override
                public SoundType getSoundType(BlockState state, LevelReader level, BlockPos pos, Entity entity) {
                    return SoundType.ANVIL;
                }
            };
            Registry.register(builtinBlocks, SOUND_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
