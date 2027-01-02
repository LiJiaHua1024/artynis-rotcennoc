package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.GameType;

/**
 * Q0391: {@code net/minecraft/commands/Commands#sendCommands(ServerPlayer)}.
 *
 * <p>Covers {@code Commands.java.patch#4.1}: using {@code CommandHelper.mergeCommandNode} so a
 * redirect node registered before its target preserves its redirect link.
 */
public final class Q0391Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0391";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0391Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        CommandBuildContext buildCtx =
                CommandBuildContext.simple(server.registryAccess(), FeatureFlags.REGISTRY.allFlags());
        Commands commands = new Commands(Commands.CommandSelection.ALL, buildCtx);

        LiteralCommandNode<CommandSourceStack> targetNode = Commands.literal("q0391_target")
                .then(Commands.literal("sub").executes(c -> 1))
                .build();
        LiteralCommandNode<CommandSourceStack> aliasNode = Commands.literal("q0391_alias")
                .redirect(targetNode)
                .build();
        // Register alias before target so vanilla fillUsableCommands visits alias before target is mapped.
        commands.getDispatcher().getRoot().addChild(aliasNode);
        commands.getDispatcher().getRoot().addChild(targetNode);

        final ClientboundCommandsPacket[] captured = new ClientboundCommandsPacket[]{null};
        ServerGamePacketListenerImpl prevConn = player.connection;
        Connection captureNet = new Connection(PacketFlow.SERVERBOUND) {
            @Override
            public boolean isConnected() {
                return true;
            }

            @Override
            public void send(Packet<?> packet) {
                send(packet, null);
            }

            @Override
            public void send(Packet<?> packet, PacketSendListener listener) {
                if (packet instanceof ClientboundCommandsPacket cmdPkt) {
                    captured[0] = cmdPkt;
                }
            }
        };
        player.connection = new ServerGamePacketListenerImpl(server, captureNet, player);

        try {
            commands.sendCommands(player);
        } finally {
            player.connection = prevConn;
        }

        JsonObject out = new JsonObject();
        out.addProperty("packetCaptured", captured[0] != null);
        if (captured[0] != null) {
            RootCommandNode<SharedSuggestionProvider> sentRoot = captured[0].getRoot(buildCtx);
            CommandNode<SharedSuggestionProvider> sentAlias = sentRoot.getChild("q0391_alias");
            CommandNode<SharedSuggestionProvider> sentTarget = sentRoot.getChild("q0391_target");
            out.addProperty("hasAlias", sentAlias != null);
            out.addProperty("hasTarget", sentTarget != null);
            out.addProperty("aliasHasRedirect", sentAlias != null && sentAlias.getRedirect() != null);
            out.addProperty("aliasRedirectName",
                    sentAlias != null && sentAlias.getRedirect() != null ? sentAlias.getRedirect().getName() : "null");
            out.addProperty("targetHasSub", sentTarget != null && sentTarget.getChild("sub") != null);
        }
        ctx.recordReturn("Commands.sendCommands", out);
    }
}
