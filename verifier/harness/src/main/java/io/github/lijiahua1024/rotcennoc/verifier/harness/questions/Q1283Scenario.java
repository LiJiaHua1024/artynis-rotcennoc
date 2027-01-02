package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.testmod.TestHooks;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;

import java.util.List;

/**
 * Q1283: {@code net/minecraft/world/level/block/TntBlock#m_5707_} (playerWillDestroy).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/TntBlock.java.patch#3.1}:
 * calling {@code onCaughtFire(state, level, pos, null, null)} when an unstable TNT block is destroyed by a survival player.
 */
public final class Q1283Scenario implements QuestionScenario {
    private static final ResourceLocation CUSTOM_TNT_ID =
            new ResourceLocation(TestMod.MOD_ID, "q1283_custom_tnt");

    @Override
    public String questionId() {
        return "Q1283";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        QuestionArena.clearArena(level);
        TntBlock customTnt = getOrRegisterCustomTnt();
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1283Player", QuestionArena.ORIGIN.offset(2, 0, 0), GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        try (QuestionArena.TestHookScope hooks = QuestionArena.testHooks(ctx, () -> currentCase[0])) {
            runCase(level, player, customTnt, "survival_unstable", GameType.SURVIVAL, true, currentCase, ctx);
            runCase(level, player, customTnt, "creative_unstable", GameType.CREATIVE, true, currentCase, ctx);
            runCase(level, player, customTnt, "survival_stable", GameType.SURVIVAL, false, currentCase, ctx);
        } finally {
            QuestionArena.clearArena(level);
        }
    }

    private static void runCase(ServerLevel level, ServerPlayer player, TntBlock tnt, String caseName,
                                GameType gameType, boolean unstable, String[] currentCase, ScenarioContext ctx) {
        currentCase[0] = caseName;
        player.gameMode.changeGameModeForPlayer(gameType);
        BlockPos pos = QuestionArena.ORIGIN;
        BlockState state = tnt.defaultBlockState().setValue(TntBlock.UNSTABLE, unstable);
        level.setBlock(pos, state, 3);
        try {
            tnt.playerWillDestroy(level, pos, state, player);
            List<PrimedTnt> primed = level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX);
            JsonObject out = new JsonObject();
            out.addProperty("case", caseName);
            out.addProperty("primedTntCount", primed.size());
            ctx.recordReturn("TntBlock.playerWillDestroy", out);
        } finally {
            for (PrimedTnt pt : level.getEntitiesOfClass(PrimedTnt.class, QuestionArena.ARENA_BOX)) {
                pt.discard();
            }
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    @SuppressWarnings("unchecked")
    private static TntBlock getOrRegisterCustomTnt() {
        Block existing = ForgeRegistries.BLOCKS.getValue(CUSTOM_TNT_ID);
        if (ForgeRegistries.BLOCKS.containsKey(CUSTOM_TNT_ID) && existing instanceof TntBlock tnt) {
            return tnt;
        }
        ForgeRegistry<Block> blockReg = (ForgeRegistry<Block>) ForgeRegistries.BLOCKS;
        MappedRegistry<?> builtinBlocks = (MappedRegistry<?>) (Object) BuiltInRegistries.BLOCK;
        builtinBlocks.unfreeze();
        blockReg.unfreeze();
        try {
            TntBlock tnt = new TntBlock(BlockBehaviour.Properties.copy(Blocks.TNT)) {
                @Override
                public void onCaughtFire(BlockState state, Level world, BlockPos pos,
                                         Direction face, LivingEntity igniter) {
                    TestHooks.emit("Q1283.onCaughtFire",
                            "faceNull", face == null,
                            "igniterNull", igniter == null);
                    super.onCaughtFire(state, world, pos, face, igniter);
                }
            };
            blockReg.register(CUSTOM_TNT_ID, tnt);
            return tnt;
        } finally {
            blockReg.freeze();
            builtinBlocks.freeze();
        }
    }
}
