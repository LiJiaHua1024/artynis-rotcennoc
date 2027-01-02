package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.commands.arguments.selector.EntitySelectorParser;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.server.permission.PermissionAPI;

import java.util.UUID;

/**
 * Q0401: {@code net/minecraft/commands/arguments/selector/EntitySelector#checkPermissions}.
 *
 * <p>Covers {@code EntitySelector.java.patch#1.1}: delegating to
 * {@code ForgeHooks.canUseEntitySelectors(source)} instead of checking {@code source.hasPermission(2)}.
 * Exercises a {@link CommandSourceStack} whose {@code hasPermission(int)} returns {@code false}
 * while its backing {@link ServerPlayer} returns {@code true} for {@code hasPermissions(2)}.
 */
public final class Q0401Scenario implements QuestionScenario {
    private static final UUID OP_UUID = UUID.fromString("00000000-0000-0000-0000-000000000401");
    private static final UUID NON_OP_UUID = UUID.fromString("00000000-0000-0000-0000-000000000402");

    @Override
    public String questionId() {
        return "Q0401";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        EntitySelector atAll;
        EntitySelector plainName;
        try {
            atAll = new EntitySelectorParser(new StringReader("@a")).parse();
            plainName = new EntitySelectorParser(new StringReader("Q0401Nobody")).parse();
        } catch (CommandSyntaxException e) {
            throw new IllegalStateException("Failed to parse selectors for Q0401", e);
        }

        CommandSourceStack perm2Source = new CommandSourceStack(
                CommandSource.NULL, Vec3.atCenterOf(QuestionArena.ORIGIN), Vec2.ZERO,
                level, 2, "Q0401Op", Component.literal("Q0401Op"), server, null);
        CommandSourceStack perm0NoEntity = new CommandSourceStack(
                CommandSource.NULL, Vec3.atCenterOf(QuestionArena.ORIGIN), Vec2.ZERO,
                level, 0, "Q0401NonOp", Component.literal("Q0401NonOp"), server, null);

        ServerPlayer opPlayer = new ServerPlayer(server, level, new GameProfile(OP_UUID, "Q0401OpPlayer")) {
            @Override
            public boolean hasPermissions(int levelReq) {
                return levelReq <= 2;
            }
        };
        ServerPlayer nonOpPlayer = new ServerPlayer(server, level, new GameProfile(NON_OP_UUID, "Q0401NonOpPlayer")) {
            @Override
            public boolean hasPermissions(int levelReq) {
                return false;
            }
        };

        // CommandSourceStack denies hasPermission(2), while attached player allows it.
        CommandSourceStack cssDenyPlayerOp = new CommandSourceStack(
                CommandSource.NULL, Vec3.atCenterOf(QuestionArena.ORIGIN), Vec2.ZERO,
                level, 0, "Q0401HybridOp", Component.literal("Q0401HybridOp"), server, opPlayer) {
            @Override
            public boolean hasPermission(int levelReq) {
                return false;
            }
        };
        CommandSourceStack cssAllowPlayerNonOp = new CommandSourceStack(
                CommandSource.NULL, Vec3.atCenterOf(QuestionArena.ORIGIN), Vec2.ZERO,
                level, 2, "Q0401HybridAllowNonOp", Component.literal("Q0401HybridAllowNonOp"), server, nonOpPlayer) {
            @Override
            public boolean hasPermission(int levelReq) {
                return levelReq <= 2;
            }
        };
        CommandSourceStack cssDenyPlayerNonOp = new CommandSourceStack(
                CommandSource.NULL, Vec3.atCenterOf(QuestionArena.ORIGIN), Vec2.ZERO,
                level, 0, "Q0401HybridNonOp", Component.literal("Q0401HybridNonOp"), server, nonOpPlayer) {
            @Override
            public boolean hasPermission(int levelReq) {
                return false;
            }
        };

        boolean wasOp = server.getPlayerList().isOp(opPlayer.getGameProfile());
        try {
            server.getPlayerList().op(opPlayer.getGameProfile());
            runCase(ctx, "plain_name_perm0", plainName, perm0NoEntity);
            runCase(ctx, "selector_perm2", atAll, perm2Source);
            runCase(ctx, "selector_perm0_no_entity", atAll, perm0NoEntity);
            runCase(ctx, "selector_css_deny_player_op", atAll, cssDenyPlayerOp);
            runCase(ctx, "selector_css_allow_player_nonop", atAll, cssAllowPlayerNonOp);
            runCase(ctx, "selector_css_deny_player_nonop", atAll, cssDenyPlayerNonOp);
            JsonObject diag = new JsonObject();
            diag.addProperty("permApiOp", PermissionAPI.getPermission(opPlayer, ForgeMod.USE_SELECTORS_PERMISSION));
            diag.addProperty("permApiNonOp", PermissionAPI.getPermission(nonOpPlayer, ForgeMod.USE_SELECTORS_PERMISSION));
            diag.addProperty("opHasPerm2", opPlayer.hasPermissions(2));
            diag.addProperty("cssDenyHasPerm2", cssDenyPlayerOp.hasPermission(2));
            ctx.recordReturn("EntitySelector.checkPermissions.diag", diag);
        } finally {
            if (!wasOp) {
                server.getPlayerList().deop(opPlayer.getGameProfile());
            }
        }
    }

    private static void runCase(ScenarioContext ctx, String caseName, EntitySelector selector, CommandSourceStack source) {
        boolean allowed = false;
        boolean syntaxError = false;
        int count = -1;
        try {
            count = selector.findPlayers(source).size();
            allowed = true;
        } catch (CommandSyntaxException ex) {
            syntaxError = true;
        }
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("allowed", allowed);
        out.addProperty("syntaxError", syntaxError);
        out.addProperty("count", count);
        ctx.recordReturn("EntitySelector.checkPermissions", out);
    }
}
