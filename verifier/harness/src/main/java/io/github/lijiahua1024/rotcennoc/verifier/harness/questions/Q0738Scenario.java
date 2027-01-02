package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Q0738: {@code net/minecraft/world/entity/LivingEntity#m_21297_} (handleOnClimbable).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/LivingEntity.java.patch#43.1}:
 * checking {@code state.isScaffolding(this)} instead of {@code state.is(Blocks.SCAFFOLDING)}.
 */
public final class Q0738Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_SCAFF_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0738_custom_scaffolding");
    private static final BlockPos POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0738";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customScaff = getOrRegisterCustomScaffolding();
        UUID uuid = UUID.nameUUIDFromBytes("artynis-question-player:Q0738Player".getBytes(StandardCharsets.UTF_8));
        TestPlayer player = new TestPlayer(server, level, new GameProfile(uuid, "Q0738Player"));
        RecordingPacketListener.attach(server, player, ctx, false);
        player.setPos(POS.getX() + 0.5, POS.getY(), POS.getZ() + 0.5);
        player.setShiftKeyDown(true);

        try {
            runCase(level, ctx, player, "custom_scaffolding", customScaff.defaultBlockState());
            runCase(level, ctx, player, "vanilla_scaffolding", Blocks.SCAFFOLDING.defaultBlockState());
            runCase(level, ctx, player, "vanilla_ladder", Blocks.LADDER.defaultBlockState());
        } finally {
            level.setBlock(POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            player.discard();
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, TestPlayer player,
                                String caseName, BlockState feetState) {
        level.setBlock(POS, feetState, Block.UPDATE_CLIENTS);
        player.setPos(POS.getX() + 0.5, POS.getY(), POS.getZ() + 0.5);
        Vec3 result = player.invokeHandleOnClimbable(new Vec3(0.0, -0.5, 0.0));

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("motionY", NbtJson.d(result.y));
        ctx.recordReturn("LivingEntity.handleOnClimbable", out);
    }

    private static final class TestPlayer extends ServerPlayer {
        TestPlayer(MinecraftServer server, ServerLevel level, GameProfile profile) {
            super(server, level, profile);
        }

        Vec3 invokeHandleOnClimbable(Vec3 motion) {
            return this.handleOnClimbable(motion);
        }
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterCustomScaffolding() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_SCAFF_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_SCAFF_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block custom = new Block(BlockBehaviour.Properties.copy(Blocks.STONE).noCollission()) {
                @Override
                public boolean isLadder(BlockState state, LevelReader level, BlockPos pos, LivingEntity entity) {
                    return true;
                }

                @Override
                public boolean isScaffolding(BlockState state, LevelReader level, BlockPos pos, LivingEntity entity) {
                    return true;
                }
            };
            blockReg.register(CUSTOM_SCAFF_ID, custom);
            return custom;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
