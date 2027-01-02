package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.Optional;

/**
 * Q0914: {@code net/minecraft/world/entity/player/Player#m_36130_} (findRespawnPositionAndUseSpawnBlock).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Player.java.patch#30.1}:
 * delegating {@code !force} branch to {@code blockstate.getRespawnPosition(...)}.
 */
public final class Q0914Scenario implements QuestionScenario {
    private static final ResourceLocation RESPAWN_BLOCK_ID =
            new ResourceLocation(TestMod.MOD_ID, "q0914_respawn_block");
    private static final BlockPos TARGET_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0914";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Block customBlock = getOrRegisterRespawnBlock();
        try {
            level.setBlock(TARGET_POS, customBlock.defaultBlockState(), 3);
            Optional<Vec3> notForced = Player.findRespawnPositionAndUseSpawnBlock(level, TARGET_POS, 0.0f, false, false);
            Optional<Vec3> forced = Player.findRespawnPositionAndUseSpawnBlock(level, TARGET_POS, 0.0f, true, false);
            level.setBlock(TARGET_POS, Blocks.STONE.defaultBlockState(), 3);
            Optional<Vec3> stone = Player.findRespawnPositionAndUseSpawnBlock(level, TARGET_POS, 0.0f, false, false);

            record(ctx, "custom_not_forced", notForced);
            record(ctx, "custom_forced", forced);
            record(ctx, "stone_not_forced", stone);
        } finally {
            level.setBlock(TARGET_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void record(ScenarioContext ctx, String caseName, Optional<Vec3> pos) {
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("present", pos.isPresent());
        if (pos.isPresent()) {
            out.add("pos", NbtJson.vec3(pos.get()));
        }
        ctx.recordReturn("Player.findRespawnPositionAndUseSpawnBlock", out);
    }

    @SuppressWarnings("unchecked")
    private static Block getOrRegisterRespawnBlock() {
        Block existing = ForgeRegistries.BLOCKS.getValue(RESPAWN_BLOCK_ID);
        if (ForgeRegistries.BLOCKS.containsKey(RESPAWN_BLOCK_ID) && existing != null) {
            return existing;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<Block> builtinBlocks = (MappedRegistry<Block>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            Block block = new Block(BlockBehaviour.Properties.copy(Blocks.STONE)) {
                @Override
                public Optional<Vec3> getRespawnPosition(BlockState state, EntityType<?> type, LevelReader levelReader,
                                                         BlockPos pos, float orientation, LivingEntity entity) {
                    return Optional.of(new Vec3(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5));
                }
            };
            Registry.register(builtinBlocks, RESPAWN_BLOCK_ID, block);
            return block;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
