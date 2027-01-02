package io.github.lijiahua1024.rotcennoc.verifier.harness.questions;

import com.google.gson.JsonObject;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionArena;
import io.github.lijiahua1024.rotcennoc.verifier.harness.QuestionScenario;
import io.github.lijiahua1024.rotcennoc.verifier.harness.ScenarioContext;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraftforge.event.entity.ProjectileImpactEvent;

/**
 * Q0942: {@code net/minecraft/world/entity/projectile/FishingHook#m_37171_} (checkCollision).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/projectile/FishingHook.java.patch#2.1}:
 * {@code if (hit.getType() == MISS || !ForgeEventFactory.onProjectileImpact(this, hit)) this.onHit(hit);}.
 */
public final class Q0942Scenario implements QuestionScenario {
    @Override
    public String questionId() {
        return "Q0942";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0942Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.FISHING_ROD));

        Pig target = EntityType.PIG.create(level);
        if (target == null) {
            throw new IllegalStateException("Failed to create Pig");
        }
        target.setPos(QuestionArena.ORIGIN.getX() + 1.5, QuestionArena.ORIGIN.getY() + 1.0, QuestionArena.ORIGIN.getZ() + 0.5);
        target.setNoAi(true);
        target.setNoGravity(true);

        final FishingHook[] activeHook = new FishingHook[]{null};
        final boolean[] skipImpact = new boolean[]{false};
        final String[] currentCase = new String[]{""};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            level.addFreshEntity(target);
            events.on((ProjectileImpactEvent event) -> {
                if (activeHook[0] == null || event.getProjectile() != activeHook[0]) {
                    return;
                }
                if (skipImpact[0]) {
                    event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
                }
                JsonObject ev = new JsonObject();
                ev.addProperty("case", currentCase[0]);
                ev.addProperty("hitType", event.getRayTraceResult().getType().name());
                ev.addProperty("impactResult", event.getImpactResult().name());
                ctx.recordEvent("ProjectileImpactEvent", ev);
            });

            // Case 1: hit entity, event skips impact -> hook does not attach.
            runCase(ctx, level, player, target, activeHook, skipImpact, currentCase,
                    "hit_entity_skip", true, true);

            // Case 2: hit entity, event allows impact -> hook attaches to target.
            runCase(ctx, level, player, target, activeHook, skipImpact, currentCase,
                    "hit_entity_allow", true, false);

            // Case 3: miss -> no ProjectileImpactEvent fired.
            runCase(ctx, level, player, target, activeHook, skipImpact, currentCase,
                    "miss_air", false, false);
        } finally {
            if (activeHook[0] != null && !activeHook[0].isRemoved()) {
                activeHook[0].discard();
            }
            target.discard();
            player.getInventory().clearContent();
        }
    }

    private static void runCase(ScenarioContext ctx, ServerLevel level, ServerPlayer player, Pig target,
                                FishingHook[] activeHook, boolean[] skipImpact, String[] currentCase,
                                String caseName, boolean aimAtTarget, boolean skip) {
        if (activeHook[0] != null && !activeHook[0].isRemoved()) {
            activeHook[0].discard();
        }
        FishingHook hook = new FishingHook(player, level, 0, 0);
        if (aimAtTarget) {
            hook.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY() + 1.3, QuestionArena.ORIGIN.getZ() + 0.5);
            hook.setDeltaMovement(1.2, 0.0, 0.0);
        } else {
            hook.setPos(QuestionArena.ORIGIN.getX() + 0.5, QuestionArena.ORIGIN.getY() + 3.0, QuestionArena.ORIGIN.getZ() + 0.5);
            hook.setDeltaMovement(0.0, 0.5, 0.0);
        }
        activeHook[0] = hook;
        currentCase[0] = caseName;
        skipImpact[0] = skip;
        hook.tick();
        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("hookedTarget", hook.getHookedIn() == target);
        ctx.recordReturn("FishingHook.checkCollision", out);
        hook.discard();
        activeHook[0] = null;
    }
}
