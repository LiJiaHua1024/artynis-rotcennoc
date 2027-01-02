package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.entity.player.PlayerEvent;

/**
 * Q0918: {@code net/minecraft/world/entity/player/Player#m_36298_} (hasCorrectToolForDrops).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/player/Player.java.patch#11.2}:
 * wrapping the result with {@code ForgeEventFactory.doPlayerHarvestCheck(this, state, vanillaResult)}.
 */
public final class Q0918Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0918";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0918Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        ItemStack prevMain = player.getMainHandItem().copy();

        final String[] currentCase = new String[]{""};
        final Boolean[] overrideHarvest = new Boolean[]{null};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayerEvent.HarvestCheck event) -> {
                if (event.getEntity() != player || currentCase[0].isEmpty()) {
                    return;
                }
                boolean defaultCan = event.canHarvest();
                if (overrideHarvest[0] != null) {
                    event.setCanHarvest(overrideHarvest[0]);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("block", BuiltInRegistries.BLOCK.getKey(event.getTargetBlock().getBlock()).toString());
                ev.addProperty("defaultCanHarvest", defaultCan);
                ev.addProperty("afterCanHarvest", event.canHarvest());
                ctx.recordEvent("PlayerEvent.HarvestCheck", ev);
            });

            runCase(ctx, player, currentCase, overrideHarvest, "dirt_default",
                    Blocks.DIRT.defaultBlockState(), ItemStack.EMPTY, null);
            runCase(ctx, player, currentCase, overrideHarvest, "dirt_forced_false",
                    Blocks.DIRT.defaultBlockState(), ItemStack.EMPTY, Boolean.FALSE);
            runCase(ctx, player, currentCase, overrideHarvest, "stone_hand_forced_true",
                    Blocks.STONE.defaultBlockState(), ItemStack.EMPTY, Boolean.TRUE);
            runCase(ctx, player, currentCase, overrideHarvest, "stone_pickaxe_default",
                    Blocks.STONE.defaultBlockState(), new ItemStack(Items.DIAMOND_PICKAXE), null);
        } finally {
            player.setItemInHand(InteractionHand.MAIN_HAND, prevMain);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerPlayer player, String[] currentCase,
                                Boolean[] overrideHarvest, String caseName, BlockState state,
                                ItemStack held, Boolean forceResult) {
        player.setItemInHand(InteractionHand.MAIN_HAND, held);
        overrideHarvest[0] = forceResult;
        currentCase[0] = caseName;
        boolean canHarvest = player.hasCorrectToolForDrops(state);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("canHarvest", canHarvest);
        ctx.recordReturn("Player.hasCorrectToolForDrops", out);
    }
}
