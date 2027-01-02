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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.PlayLevelSoundEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.UUID;

/**
 * Q0837: {@code net/minecraft/world/entity/animal/horse/AbstractHorse#m_7355_} (playStepSound).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/horse/AbstractHorse.java.patch#2.1}
 * and {@code #2.2}: context-sensitive {@code BlockState#getSoundType(LevelReader, BlockPos, Entity)}.
 */
public final class Q0837Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0837_custom_sound_block");
    private static final UUID HORSE_UUID = UUID.fromString("00000000-0000-4000-8000-000000000837");
    private static final BlockPos GROUND_POS = QuestionArena.ORIGIN.below();

    @Override
    public String questionId() {
        return "Q0837";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customBlock = getOrRegisterCustomSoundBlock();
        TestHorse horse = new TestHorse(level);
        horse.setUUID(HORSE_UUID);
        horse.setNoAi(true);
        horse.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayLevelSoundEvent.AtPosition event) -> {
                if (currentCase[0].isEmpty() || event.getSound() == null) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("sound", event.getSound().value().getLocation().toString());
                ctx.recordEvent("PlayLevelSoundEvent.AtPosition", ev);
            });

            // Case 1 (#2.1): custom ground returns SoundType.ANVIL via Forge 4-arg getSoundType.
            level.setBlock(GROUND_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(GROUND_POS, customBlock.defaultBlockState(), Block.UPDATE_CLIENTS);
            currentCase[0] = "custom_ground";
            horse.invokePlayStepSound(GROUND_POS, customBlock.defaultBlockState());

            // Case 2 (#2.2): snow layer on top of ground exercises the Blocks.SNOW branch.
            level.setBlock(GROUND_POS.above(), Blocks.SNOW.defaultBlockState(), Block.UPDATE_CLIENTS);
            currentCase[0] = "snow_above_ground";
            horse.invokePlayStepSound(GROUND_POS, customBlock.defaultBlockState());

            // Case 3: non-solid / liquid block skips step sound logic.
            currentCase[0] = "liquid_skip";
            horse.invokePlayStepSound(GROUND_POS, Blocks.WATER.defaultBlockState());
        } finally {
            horse.discard();
            level.setBlock(GROUND_POS.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(GROUND_POS, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomSoundBlock() {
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
                public SoundType getSoundType(BlockState state, LevelReader level, BlockPos pos, Entity entity) {
                    return SoundType.ANVIL;
                }
            };
            blockReg.register(CUSTOM_BLOCK_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }

    private static final class TestHorse extends Horse {
        TestHorse(Level level) {
            super(EntityType.HORSE, level);
        }

        void invokePlayStepSound(BlockPos pos, BlockState state) {
            this.playStepSound(pos, state);
        }
    }
}
