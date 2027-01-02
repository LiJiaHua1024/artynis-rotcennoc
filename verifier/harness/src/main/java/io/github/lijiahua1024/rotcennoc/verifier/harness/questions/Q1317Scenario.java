package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.level.PistonEvent;

/**
 * Q1317: {@code net/minecraft/world/level/block/piston/PistonBaseBlock#m_8133_} (triggerEvent).
 *
 * <p>Covers all 3 Forge changes: Pre on extend (#1.1), Pre on retract (#2.1), and Post (#3.1).
 */
public final class Q1317Scenario implements QuestionScenario {
    private static final BlockPos PISTON_POS = QuestionArena.ORIGIN;
    private static final BlockPos HEAD_POS = PISTON_POS.east();
    private static final BlockPos POWER_POS = PISTON_POS.west();

    @Override
    public String questionId() {
        return "Q1317";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        final boolean[] cancelPre = new boolean[]{false};
        final String[] currentCase = new String[]{""};
        final boolean[] capturing = new boolean[]{false};

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((PistonEvent.Pre event) -> {
                if (!capturing[0] || !PISTON_POS.equals(event.getPos())) {
                    return;
                }
                if (cancelPre[0]) {
                    event.setCanceled(true);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("moveType", event.getPistonMoveType().name());
                ev.addProperty("direction", event.getDirection().name());
                ev.addProperty("canceled", event.isCanceled());
                ctx.recordEvent("PistonEvent.Pre", ev);
            });
            events.on((PistonEvent.Post event) -> {
                if (!capturing[0] || !PISTON_POS.equals(event.getPos())) {
                    return;
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("moveType", event.getPistonMoveType().name());
                ev.addProperty("direction", event.getDirection().name());
                ctx.recordEvent("PistonEvent.Post", ev);
            });

            int dir = Direction.EAST.get3DDataValue();
            BlockState retracted = Blocks.PISTON.defaultBlockState()
                    .setValue(PistonBaseBlock.FACING, Direction.EAST)
                    .setValue(PistonBaseBlock.EXTENDED, false);
            BlockState extended = Blocks.PISTON.defaultBlockState()
                    .setValue(PistonBaseBlock.FACING, Direction.EAST)
                    .setValue(PistonBaseBlock.EXTENDED, true);
            BlockState head = Blocks.PISTON_HEAD.defaultBlockState()
                    .setValue(PistonHeadBlock.FACING, Direction.EAST);

            // Power west face during extend so triggerEvent keeps eventId == 0 and enters the extend branch (#1.1).
            runCase(ctx, level, currentCase, cancelPre, capturing, "extend_cancel", retracted, Blocks.AIR.defaultBlockState(), Blocks.REDSTONE_BLOCK.defaultBlockState(), 0, dir, true);
            runCase(ctx, level, currentCase, cancelPre, capturing, "extend_allow", retracted, Blocks.AIR.defaultBlockState(), Blocks.REDSTONE_BLOCK.defaultBlockState(), 0, dir, false);
            runCase(ctx, level, currentCase, cancelPre, capturing, "retract_cancel", extended, head, Blocks.AIR.defaultBlockState(), 1, dir, true);
            runCase(ctx, level, currentCase, cancelPre, capturing, "retract_allow", extended, head, Blocks.AIR.defaultBlockState(), 1, dir, false);
        } finally {
            capturing[0] = false;
            level.setBlock(POWER_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(HEAD_POS, Blocks.AIR.defaultBlockState(), 3);
            level.setBlock(PISTON_POS, Blocks.AIR.defaultBlockState(), 3);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level,
                                String[] currentCase, boolean[] cancelPre, boolean[] capturing,
                                String caseName, BlockState baseState, BlockState headState, BlockState powerState,
                                int eventId, int dirParam, boolean cancel) {
        level.setBlock(POWER_POS, powerState, 2);
        level.setBlock(PISTON_POS, baseState, 2);
        level.setBlock(HEAD_POS, headState, 2);
        currentCase[0] = caseName;
        cancelPre[0] = cancel;
        capturing[0] = true;
        boolean result = baseState.triggerEvent(level, PISTON_POS, eventId, dirParam);
        capturing[0] = false;
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("result", result);
        ctx.recordReturn("PistonBaseBlock.triggerEvent", out);
    }
}
