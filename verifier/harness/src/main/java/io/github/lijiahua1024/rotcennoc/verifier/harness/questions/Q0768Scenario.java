package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.living.MobSpawnEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0768: {@code net/minecraft/world/entity/Mob#m_6043_} (checkDespawn).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/Mob.java.patch#6.1}:
 * checking {@code ForgeEventFactory.canEntityDespawn(this, serverLevel)} with
 * {@code DENY} (reset noActionTime, keep alive), {@code ALLOW} (discard immediately),
 * and {@code DEFAULT} (vanilla distance check).
 */
public final class Q0768Scenario implements QuestionScenario {
    private static final BlockPos NEAR_POS = QuestionArena.ORIGIN.offset(2, 0, 0);
    private static final BlockPos FAR_POS = QuestionArena.ORIGIN.offset(140, 0, 0);

    @Override
    public String questionId() {
        return "Q0768";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0768Player", NEAR_POS, GameType.SURVIVAL, ctx);
        boolean playerAdded = false;
        final Zombie[] activeZombie = new Zombie[]{null};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        final String[] currentCase = new String[]{""};
        Difficulty savedDifficulty = level.getDifficulty();

        try (QuestionArena.EventScope events = QuestionArena.events()) {
            // Ensure hostile mob checkDespawn does not short-circuit on PEACEFUL (forge-run1 vs fast-catalog).
            server.setDifficulty(Difficulty.NORMAL, true);
            level.addNewPlayer(player);
            playerAdded = true;

            events.on((MobSpawnEvent.AllowDespawn event) -> {
                if (activeZombie[0] == null || event.getEntity() != activeZombie[0]) {
                    return;
                }
                event.setResult(forcedResult[0]);
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("result", event.getResult().name());
                ctx.recordEvent("AllowDespawn", ev);
            });

            runCase(ctx, level, player, activeZombie, forcedResult, currentCase,
                    "near_allow", NEAR_POS, Event.Result.ALLOW);
            runCase(ctx, level, player, activeZombie, forcedResult, currentCase,
                    "far_deny", FAR_POS, Event.Result.DENY);
            runCase(ctx, level, player, activeZombie, forcedResult, currentCase,
                    "far_default", FAR_POS, Event.Result.DEFAULT);
            runCase(ctx, level, player, activeZombie, forcedResult, currentCase,
                    "near_default", NEAR_POS, Event.Result.DEFAULT);
        } finally {
            if (activeZombie[0] != null && !activeZombie[0].isRemoved()) {
                activeZombie[0].discard();
            }
            if (playerAdded) {
                level.removePlayerImmediately(player, Entity.RemovalReason.DISCARDED);
            }
            server.setDifficulty(savedDifficulty, true);
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player,
                                Zombie[] activeZombie, Event.Result[] forcedResult, String[] currentCase,
                                String caseName, BlockPos playerPos, Event.Result result) {
        if (activeZombie[0] != null && !activeZombie[0].isRemoved()) {
            activeZombie[0].discard();
        }
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) {
            throw new IllegalStateException("Failed to create Zombie");
        }
        zombie.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY(), QuestionArena.ORIGIN.getZ() + 0.5);
        zombie.setNoAi(true);
        zombie.setNoGravity(true);
        zombie.setNoActionTime(700);
        activeZombie[0] = zombie;

        player.setPos(playerPos.getX() + 0.5, playerPos.getY(), playerPos.getZ() + 0.5);
        currentCase[0] = caseName;
        forcedResult[0] = result;
        zombie.checkDespawn();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("removed", zombie.isRemoved());
        out.addProperty("noActionTime", zombie.getNoActionTime());
        ctx.recordReturn("Mob.checkDespawn", out);
        zombie.discard();
    }
}
