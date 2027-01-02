package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraftforge.event.entity.player.PlayerEvent;

/**
 * Q1324: {@code net/minecraft/world/level/block/state/BlockBehaviour#m_5880_} (getDestroyProgress).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/state/BlockBehaviour.java.patch#3.1}:
 * {@code ForgeHooks.isCorrectToolForDrops} and {@code player.getDigSpeed(state, pos)}.
 */
public final class Q1324Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q1324";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1324Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        final boolean[] overrideHarvest = new boolean[]{false};
        final float[] overrideSpeed = new float[]{-1.0f};
        final int[] breakSpeedPosPresent = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerEvent.HarvestCheck event) -> {
                if (event.getEntity() == player && overrideHarvest[0]) {
                    event.setCanHarvest(true);
                }
            });
            // Player.getDestroySpeed(state) delegates to getDigSpeed(state, null), so only Forge's
            // BlockBehaviour.getDestroyProgress patch passes the target BlockPos into BreakSpeed.
            events.on((PlayerEvent.BreakSpeed event) -> {
                if (event.getEntity() == player && overrideSpeed[0] >= 0.0f
                        && event.getPosition().isPresent()
                        && QuestionArena.ORIGIN.equals(event.getPosition().get())) {
                    breakSpeedPosPresent[0]++;
                    event.setNewSpeed(overrideSpeed[0]);
                }
            });

            overrideHarvest[0] = false;
            overrideSpeed[0] = -1.0f;
            float baseObsidian = Blocks.OBSIDIAN.getDestroyProgress(
                    Blocks.OBSIDIAN.defaultBlockState(), player, level, QuestionArena.ORIGIN);

            overrideHarvest[0] = true;
            overrideSpeed[0] = -1.0f;
            float harvestOverride = Blocks.OBSIDIAN.getDestroyProgress(
                    Blocks.OBSIDIAN.defaultBlockState(), player, level, QuestionArena.ORIGIN);

            overrideHarvest[0] = false;
            overrideSpeed[0] = 50.0f;
            float speedOverride = Blocks.OBSIDIAN.getDestroyProgress(
                    Blocks.OBSIDIAN.defaultBlockState(), player, level, QuestionArena.ORIGIN);

            float bedrock = Blocks.BEDROCK.getDestroyProgress(
                    Blocks.BEDROCK.defaultBlockState(), player, level, QuestionArena.ORIGIN);

            JsonObject out = new JsonObject();
            out.addProperty("baseObsidian", NbtJson.f(baseObsidian));
            out.addProperty("harvestOverride", NbtJson.f(harvestOverride));
            out.addProperty("speedOverride", NbtJson.f(speedOverride));
            out.addProperty("breakSpeedPosPresent", breakSpeedPosPresent[0]);
            out.addProperty("bedrock", NbtJson.f(bedrock));
            ctx.recordReturn("BlockBehaviour.getDestroyProgress", out);
        } finally {
            player.getInventory().clearContent();
        }
    }
}
