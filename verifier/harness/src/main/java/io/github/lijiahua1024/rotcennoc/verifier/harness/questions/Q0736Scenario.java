package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stat;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.LivingUseTotemEvent;

import java.util.UUID;

/**
 * Q0736: {@code net/minecraft/world/entity/LivingEntity#m_21262_} (checkTotemDeathProtection).
 *
 * <p>Covers both Forge edits in {@code LivingEntity.java.patch}:
 * <ul>
 *   <li>#22.1: gating totem consumption with {@code ForgeHooks.onLivingUseTotem}</li>
 *   <li>#23.1: calling {@code serverplayer.awardStat(stat, 1)} instead of {@code awardStat(stat)}</li>
 * </ul>
 */
public final class Q0736Scenario implements QuestionScenario {
    private static final UUID PLAYER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000736");

    @Override
    public String questionId() {
        return "Q0736";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final int[] singleStatCalls = new int[]{0};
        final int[] amountStatCalls = new int[]{0};
        ServerPlayer player = new ServerPlayer(server, level, new GameProfile(PLAYER_UUID, "Q0736Player")) {
            @Override
            public void awardStat(Stat<?> stat) {
                singleStatCalls[0]++;
                super.awardStat(stat);
            }

            @Override
            public void awardStat(Stat<?> stat, int amount) {
                amountStatCalls[0]++;
                super.awardStat(stat, amount);
            }
        };
        RecordingPacketListener.attach(server, player, ctx, false);
        player.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelTotem = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingUseTotemEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if (cancelTotem[0]) {
                    event.setCanceled(true);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("hand", event.getHandHolding().name());
                data.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingUseTotemEvent", data);
            });

            runCase(level, player, ctx, currentCase, cancelTotem, singleStatCalls, amountStatCalls,
                    "totem_allowed", true, false);
            runCase(level, player, ctx, currentCase, cancelTotem, singleStatCalls, amountStatCalls,
                    "totem_canceled", true, true);
            runCase(level, player, ctx, currentCase, cancelTotem, singleStatCalls, amountStatCalls,
                    "no_totem", false, false);
        } finally {
            resetPlayer(player);
        }
    }

    private static void runCase(ServerLevel level, ServerPlayer player, ScenarioContext ctx,
                                String[] currentCase, boolean[] cancelTotem,
                                int[] singleStatCalls, int[] amountStatCalls,
                                String caseName, boolean giveTotem, boolean cancel) {
        resetPlayer(player);
        if (giveTotem) {
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        }
        currentCase[0] = caseName;
        cancelTotem[0] = cancel;
        singleStatCalls[0] = 0;
        amountStatCalls[0] = 0;

        player.hurt(level.damageSources().fall(), 100.0F);

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("healthAfter", NbtJson.f(player.getHealth()));
        out.addProperty("deadOrDying", player.isDeadOrDying());
        out.addProperty("offhandCount", player.getItemInHand(InteractionHand.OFF_HAND).getCount());
        out.addProperty("singleStatCalls", singleStatCalls[0]);
        out.addProperty("amountStatCalls", amountStatCalls[0]);
        ctx.recordReturn("LivingEntity.checkTotemDeathProtection", out);
    }

    private static void resetPlayer(ServerPlayer player) {
        player.removeAllEffects();
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        player.invulnerableTime = 0;
        player.hurtTime = 0;
        player.setHealth(player.getMaxHealth());
        player.setAbsorptionAmount(0.0F);
    }
}
