package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.NbtJson;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.event.PlayLevelSoundEvent;

/**
 * Q0567: {@code net/minecraft/server/level/ServerLevel#m_262808_} (playSeededSound at position).
 *
 * <p>Covers {@code patches/net/minecraft/server/level/ServerLevel.java.patch#14.1}:
 * firing {@code PlayLevelSoundEvent.AtPosition}, returning early on cancel or null sound,
 * and using event-overridden sound, source, volume, and pitch.
 */
public final class Q0567Scenario implements QuestionScenario {
    private static final double SOUND_X = 2000.5;
    private static final double SOUND_Y = 100.5;
    private static final double SOUND_Z = 2000.5;

    @Override
    public String questionId() {
        return "Q0567";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final boolean[] capture = new boolean[]{false};
        final int[] mode = new int[]{0}; // 0=allow, 1=modify, 2=cancel, 3=nullSound
        final String[] currentCase = new String[]{""};
        final int[] eventCount = new int[]{0};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PlayLevelSoundEvent.AtPosition event) -> {
                if (!capture[0] || event.getLevel() != level) {
                    return;
                }
                eventCount[0]++;
                if (mode[0] == 1) {
                    event.setSound(Holder.direct(SoundEvents.ANVIL_LAND));
                    event.setSource(SoundSource.MASTER);
                    event.setNewVolume(0.25f);
                    event.setNewPitch(1.75f);
                } else if (mode[0] == 2) {
                    event.setCanceled(true);
                } else if (mode[0] == 3) {
                    event.setSound(null);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("canceled", event.isCanceled());
                ev.addProperty("soundNull", event.getSound() == null);
                ev.addProperty("source", event.getSource().name());
                ev.addProperty("volume", NbtJson.f(event.getNewVolume()));
                ev.addProperty("pitch", NbtJson.f(event.getNewPitch()));
                ctx.recordEvent("PlayLevelSoundEvent.AtPosition", ev);
            });

            runCase(ctx, level, capture, mode, currentCase, eventCount, "allow", 0);
            runCase(ctx, level, capture, mode, currentCase, eventCount, "modify", 1);
            runCase(ctx, level, capture, mode, currentCase, eventCount, "cancel", 2);
            runCase(ctx, level, capture, mode, currentCase, eventCount, "null_sound", 3);
        } finally {
            capture[0] = false;
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level,
                                boolean[] capture, int[] mode, String[] currentCase, int[] eventCount,
                                String caseName, int eventMode) {
        currentCase[0] = caseName;
        mode[0] = eventMode;
        eventCount[0] = 0;
        capture[0] = true;
        level.playSeededSound(
                null, SOUND_X, SOUND_Y, SOUND_Z,
                Holder.direct(SoundEvents.EXPERIENCE_ORB_PICKUP),
                SoundSource.PLAYERS, 0.5f, 1.2f, 42L);
        capture[0] = false;
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("eventCount", eventCount[0]);
        ctx.recordReturn("ServerLevel.playSeededSound", out);
    }
}
