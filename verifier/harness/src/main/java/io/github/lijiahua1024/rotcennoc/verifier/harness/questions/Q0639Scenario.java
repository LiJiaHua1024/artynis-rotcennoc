package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import io.github.lijiahua1024.rotcennoc.testmod.TestMod;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.RecordingPacketListener;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.critereon.ImpossibleTrigger;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.entity.player.AdvancementEvent;

import java.util.UUID;

/**
 * Q0639: {@code net/minecraft/server/players/PlayerList#m_11296_} (getPlayerAdvancements).
 *
 * <p>Covers {@code patches/net/minecraft/server/players/PlayerList.java.patch#12.1}:
 * {@code if (!(player instanceof FakePlayer)) playeradvancements.setPlayer(player);}.
 */
public final class Q0639Scenario implements QuestionScenario {
    private static final UUID SHARED_UUID = UUID.fromString("00000000-0000-4000-8000-000000000639");
    private static final ResourceLocation ADV_ID = new ResourceLocation(TestMod.MOD_ID, "q0639_adv");

    @Override
    public String questionId() {
        return "Q0639";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer realPlayer = new ServerPlayer(server, level, new GameProfile(SHARED_UUID, "Q0639Real"));
        RecordingPacketListener.attach(server, realPlayer, ctx, false);
        realPlayer.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);

        FakePlayer fakePlayer = FakePlayerFactory.get(level, new GameProfile(SHARED_UUID, "Q0639Fake"));
        Advancement adv = Advancement.Builder.advancement()
                .addCriterion("step_a", new ImpossibleTrigger.TriggerInstance())
                .build(ADV_ID);

        PlayerAdvancements advs = server.getPlayerList().getPlayerAdvancements(realPlayer);
        advs.revoke(adv, "step_a");

        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((AdvancementEvent.AdvancementProgressEvent event) -> {
                if (!ADV_ID.equals(event.getAdvancement().getId())) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("playerName", event.getEntity().getGameProfile().getName());
                ctx.recordEvent("AdvancementProgressEvent", ev);
            });

            // Case 1: Requesting advancements for a FakePlayer sharing the same UUID must NOT
            // overwrite the active real player on Forge; on reverted vanilla, award() returns false.
            currentCase[0] = "fake_does_not_overwrite";
            PlayerAdvancements afterFake = server.getPlayerList().getPlayerAdvancements(fakePlayer);
            boolean awardedAfterFake = afterFake.award(adv, "step_a");
            JsonObject c1 = new JsonObject();
            c1.addProperty("case", currentCase[0]);
            c1.addProperty("sameInstance", afterFake == advs);
            c1.addProperty("awarded", awardedAfterFake);
            ctx.recordReturn("PlayerList.getPlayerAdvancements", c1);

            // Case 2: Requesting advancements for the real player restores/updates the player reference.
            afterFake.revoke(adv, "step_a");
            currentCase[0] = "real_sets_player";
            PlayerAdvancements afterReal = server.getPlayerList().getPlayerAdvancements(realPlayer);
            boolean awardedAfterReal = afterReal.award(adv, "step_a");
            JsonObject c2 = new JsonObject();
            c2.addProperty("case", currentCase[0]);
            c2.addProperty("sameInstance", afterReal == advs);
            c2.addProperty("awarded", awardedAfterReal);
            ctx.recordReturn("PlayerList.getPlayerAdvancements", c2);
        } finally {
            advs.revoke(adv, "step_a");
            server.getPlayerList().getPlayerAdvancements(realPlayer);
        }
    }
}
