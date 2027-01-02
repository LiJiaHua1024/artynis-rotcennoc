package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.NoteBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.level.NoteBlockEvent;

/**
 * Q1254: {@code net/minecraft/world/level/block/NoteBlock#m_6227_} (use).
 *
 * <p>Covers {@code patches/net/minecraft/world/level/block/NoteBlock.java.patch#1.1}:
 * {@code ForgeHooks.onNoteChange} returning {@code -1} (cancel -> FAIL) or a custom note value.
 */
public final class Q1254Scenario implements QuestionScenario {
    private static final BlockPos NOTE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q1254";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q1254Player", NOTE_POS.south(), GameType.SURVIVAL, ctx);
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(NOTE_POS), Direction.UP, NOTE_POS, false);

        final String[] currentCase = new String[]{""};
        final boolean[] cancelNext = new boolean[]{false};
        final boolean[] overrideNote = new boolean[]{false};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((NoteBlockEvent.Change event) -> {
                if (currentCase[0].isEmpty() || !event.getPos().equals(NOTE_POS)) {
                    return;
                }
                if (cancelNext[0]) {
                    event.setCanceled(true);
                } else if (overrideNote[0]) {
                    event.setNote(NoteBlockEvent.Note.F_SHARP, NoteBlockEvent.Octave.HIGH);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("oldNote", event.getOldNote().name());
                ev.addProperty("oldOctave", event.getOldOctave().name());
                ev.addProperty("newNoteId", event.getVanillaNoteId());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("NoteBlockEvent.Change", ev);
            });

            runCase(level, ctx, player, hit, currentCase, cancelNext, overrideNote, "default_cycle", 0, false, false);
            runCase(level, ctx, player, hit, currentCase, cancelNext, overrideNote, "canceled_fails", 0, true, false);
            runCase(level, ctx, player, hit, currentCase, cancelNext, overrideNote, "override_note", 0, false, true);
        } finally {
            level.setBlock(NOTE_POS, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    private static void runCase(ServerLevel level, ScenarioContext ctx, ServerPlayer player, BlockHitResult hit,
                                String[] currentCase, boolean[] cancelNext, boolean[] overrideNote,
                                String caseName, int startNote, boolean doCancel, boolean doOverride) {
        BlockState state = Blocks.NOTE_BLOCK.defaultBlockState().setValue(NoteBlock.NOTE, startNote);
        level.setBlock(NOTE_POS, state, Block.UPDATE_CLIENTS);
        cancelNext[0] = doCancel;
        overrideNote[0] = doOverride;
        currentCase[0] = caseName;
        InteractionResult result = state.use(level, player, InteractionHand.MAIN_HAND, hit);
        currentCase[0] = "";

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result.name());
        out.addProperty("noteAfter", level.getBlockState(NOTE_POS).getValue(NoteBlock.NOTE));
        ctx.recordReturn("NoteBlock.use", out);
    }
}
