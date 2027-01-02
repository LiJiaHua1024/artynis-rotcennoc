package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.NoteBlockInstrument;
import net.minecraftforge.event.level.NoteBlockEvent;

/**
 * Q1255: {@code net/minecraft/world/level/block/NoteBlock#m_8133_} (triggerEvent).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/NoteBlock.java.patch#2.1}:
 * posting {@code NoteBlockEvent.Play}, honoring cancel, and applying overridden note/instrument.
 */
public final class Q1255Scenario implements QuestionScenario {
    private static final BlockPos NOTE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1255";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        BlockState state = Blocks.NOTE_BLOCK.defaultBlockState()
                .setValue(NoteBlock.NOTE, 3)
                .setValue(NoteBlock.INSTRUMENT, NoteBlockInstrument.HARP);
        level.setBlock(NOTE_POS, state, Block.UPDATE_CLIENTS);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelNext = new boolean[]{false};
        final boolean[] overrideNext = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((NoteBlockEvent.Play event) -> {
                if (currentCase[0].isEmpty() || !event.getPos().equals(NOTE_POS)) {
                    return;
                }
                if (cancelNext[0]) {
                    event.setCanceled(true);
                } else if (overrideNext[0]) {
                    event.setNote(NoteBlockEvent.Note.C, NoteBlockEvent.Octave.MID);
                    event.setInstrument(NoteBlockInstrument.BELL);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("noteId", event.getVanillaNoteId());
                ev.addProperty("instrument", event.getInstrument().name());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("NoteBlockEvent.Play", ev);
            });

            runCase(level, ctx, state, currentCase, cancelNext, overrideNext, "allow_play", false, false);
            runCase(level, ctx, state, currentCase, cancelNext, overrideNext, "cancel_play", true, false);
            runCase(level, ctx, state, currentCase, cancelNext, overrideNext, "override_play", false, true);
        } finally {
            level.setBlock(NOTE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, BlockState state,
                                String[] currentCase, boolean[] cancelNext, boolean[] overrideNext,
                                String caseName, boolean doCancel, boolean doOverride) {
        cancelNext[0] = doCancel;
        overrideNext[0] = doOverride;
        currentCase[0] = caseName;
        boolean played = Blocks.NOTE_BLOCK.triggerEvent(state, level, NOTE_POS, 0, 0);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("played", played);
        ctx.recordReturn("NoteBlock.triggerEvent", out);
    }
}
