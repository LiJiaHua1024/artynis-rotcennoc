package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * Q0400: {@code net/minecraft/commands/arguments/coordinates/BlockPosArgument#m_264205_}
 * (getLoadedBlockPos).
 *
 * <p>Covers {@code BlockPosArgument.java.patch#1.1} and {@code #1.2}: checking
 * {@code source.getUnsidedLevel().isLoaded(pos)} and {@code isInWorldBounds(pos)} instead of the
 * passed {@code ServerLevel} parameter.
 */
public final class Q0400Scenario implements QuestionScenario {
    private static final BlockPos ORIGIN = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0400";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerLevel nether = server.getLevel(Level.NETHER);
        if (nether == null) {
            throw new IllegalStateException("Nether level missing");
        }

        try {
            // Case 1 (#1.1): ORIGIN is loaded in overworld, not loaded in nether.
            runProbe(ctx, server, nether, level, ORIGIN, "src_nether_param_overworld_loaded_diff");
            // Case 2 (#1.2): (0, 280, 0) is inside overworld bounds (<320) but outside nether bounds (>=256).
            nether.getChunk(0, 0);
            runProbe(ctx, server, nether, level, new BlockPos(0, 280, 0), "src_nether_param_overworld_bounds_diff");
            // Case 3: Both agree on loaded, in-bounds ORIGIN.
            runProbe(ctx, server, level, level, ORIGIN, "both_overworld_ok");
        } finally {
            // No forced chunks added.
        }
    }

    private static void runProbe(ScenarioContext ctx, MinecraftServer server,
                                 ServerLevel sourceLevel, ServerLevel paramLevel,
                                 BlockPos pos, String caseName) {
        final String[] outcome = new String[]{""};
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        dispatcher.register(Commands.literal("q0400").then(
                Commands.argument("pos", BlockPosArgument.blockPos()).executes(c -> {
                    try {
                        BlockPos got = BlockPosArgument.getLoadedBlockPos(c, paramLevel, "pos");
                        outcome[0] = "ok:" + got.getX() + "," + got.getY() + "," + got.getZ();
                    } catch (CommandSyntaxException ex) {
                        outcome[0] = "err:" + ex.getRawMessage().getString();
                    }
                    return 1;
                })
        ));
        CommandSourceStack source = server.createCommandSourceStack()
                .withLevel(sourceLevel)
                .withSuppressedOutput();
        try {
            dispatcher.execute("q0400 " + pos.getX() + " " + pos.getY() + " " + pos.getZ(), source);
        } catch (CommandSyntaxException e) {
            outcome[0] = "parse_err:" + e.getMessage();
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("outcome", outcome[0]);
        ctx.recordReturn("BlockPosArgument.getLoadedBlockPos", out);
    }
}
