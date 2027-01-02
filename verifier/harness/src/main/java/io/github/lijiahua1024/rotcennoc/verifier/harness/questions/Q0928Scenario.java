package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.entity.living.LivingDeathEvent;

import java.util.UUID;

/**
 * Q0928: {@code net/minecraft/world/entity/player/Player#die(DamageSource)}.
 *
 * <p>Covers {@code Player.java.patch#8.1}:
 * {@code if (ForgeHooks.onLivingDeath(this, source)) return;}.
 * Subclasses {@link Player} directly because {@code ServerPlayer#die} overrides it without calling {@code super.die}.
 */
public final class Q0928Scenario implements QuestionScenario {
    private static final UUID PLAYER_UUID = UUID.fromString("00000000-0000-4000-8000-000000000928");

    @Override
    public String questionId() {
        return "Q0928";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        Player player = new Player(level, QuestionArena.ORIGIN, 0.0F, new GameProfile(PLAYER_UUID, "Q0928Player")) {
            @Override
            public boolean isSpectator() {
                return false;
            }

            @Override
            public boolean isCreative() {
                return false;
            }
        };
        final String[] currentCase = new String[]{""};
        final boolean[] cancelEvent = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((LivingDeathEvent event) -> {
                if (event.getEntity() != player) {
                    return;
                }
                if (cancelEvent[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("source", event.getSource().getMsgId());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("LivingDeathEvent", ev);
            });

            // Case 1: canceled -> returns early before calling dropEquipment / removing player.
            currentCase[0] = "die_canceled";
            cancelEvent[0] = true;
            player.getInventory().setItem(0, new ItemStack(Items.STICK, 3));
            player.die(level.damageSources().generic());
            JsonObject cancelOut = new JsonObject();
            cancelOut.addProperty("case", currentCase[0]);
            cancelOut.addProperty("itemEmptyAfter", player.getInventory().getItem(0).isEmpty());
            cancelOut.addProperty("removedAfter", player.isRemoved());
            ctx.recordReturn("Player.die", cancelOut);

            // Case 2: allowed -> runs vanilla die logic (drops inventory items).
            currentCase[0] = "die_allowed";
            cancelEvent[0] = false;
            player.getInventory().setItem(0, new ItemStack(Items.STICK, 3));
            player.die(level.damageSources().generic());
            JsonObject allowOut = new JsonObject();
            allowOut.addProperty("case", currentCase[0]);
            allowOut.addProperty("itemEmptyAfter", player.getInventory().getItem(0).isEmpty());
            allowOut.addProperty("removedAfter", player.isRemoved());
            ctx.recordReturn("Player.die", allowOut);
        } finally {
            player.getInventory().clearContent();
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, QuestionArena.ARENA_BOX)) {
                item.discard();
            }
            player.discard();
        }
    }
}
