package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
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
import net.minecraft.world.entity.animal.sniffer.Sniffer;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

/**
 * Q0840: {@code net/minecraft/world/entity/animal/sniffer/Sniffer#m_272274_} (emitDiggingParticles).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/animal/sniffer/Sniffer.java.patch#1.1}:
 * calling {@code blockstate.getSoundType(level, pos.below(), this).getHitSound()}.
 */
public final class Q0840Scenario implements QuestionScenario {
    private static final ResourceLocation SOUND_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0840_sound_block");

    @Override
    public String questionId() {
        return "Q0840";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        Block soundBlock = getOrRegisterSoundBlock();
        setFloor(level, soundBlock.defaultBlockState());

        Sniffer sniffer = new Sniffer(EntityType.SNIFFER, level);
        sniffer.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        sniffer.setNoAi(true);
        sniffer.setOnGround(true);
        level.addFreshEntity(sniffer);

        final String[] currentCase = new String[]{"digging_ticks"};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            sniffer.transitionTo(Sniffer.State.DIGGING);
            sniffer.diggingAnimationState.start(0);
            sniffer.diggingAnimationState.updateTime(0.0F, 1.0F);
            for (int i = 0; i < 20; i++) {
                sniffer.diggingAnimationState.updateTime(40.0F + i, 1.0F);
                sniffer.tick();
            }
            JsonObject out = new JsonObject();
            out.addProperty("tickCountAfter", sniffer.tickCount);
            ctx.recordReturn("Sniffer.emitDiggingParticles", out);
        } finally {
            sniffer.discard();
            setFloor(level, Blocks.STONE.defaultBlockState());
            QuestionArena.clearArena(level);
        }
    }

    private static void setFloor(ServerLevel level, BlockState state) {
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                level.setBlock(QuestionArena.ORIGIN.offset(dx, -1, dz), state, 3);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterSoundBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(SOUND_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(SOUND_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public SoundType getSoundType(BlockState state, LevelReader level, BlockPos pos, Entity entity) {
                    TestHooks.emit("Q0840.getSoundType",
                            "hasEntity", entity != null,
                            "isSniffer", entity instanceof Sniffer);
                    return SoundType.ANVIL;
                }
            };
            blockReg.register(SOUND_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
