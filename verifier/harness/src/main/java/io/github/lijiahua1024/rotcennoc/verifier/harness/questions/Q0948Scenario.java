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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.projectile.SmallFireball;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityMobGriefingEvent;
import net.minecraftforge.eventbus.api.Event;

/**
 * Q0948: {@code net/minecraft/world/entity/projectile/SmallFireball#m_8060_} (onHitBlock).
 *
 * <p>Covers {@code patches/net/minecraft/world/entity/projectile/SmallFireball.java.patch#1.1}:
 * uses {@code ForgeEventFactory.getMobGriefingEvent} instead of reading {@code RULE_MOBGRIEFING} directly.
 */
public final class Q0948Scenario implements QuestionScenario {
    private static final BlockPos HIT_POS = QuestionArena.ORIGIN.below();
    private static final BlockPos FIRE_POS = QuestionArena.ORIGIN;

    @Override
    public String questionId() {
        return "Q0948";
    }

    @Override
    public void run(MinecraftServer server, ServerLevel level, ScenarioContext ctx, long seed) {
        GameRules.BooleanValue mobGriefing = level.getGameRules().getRule(GameRules.RULE_MOBGRIEFING);
        boolean savedMobGriefing = mobGriefing.get();
        Blaze blaze = new Blaze(EntityType.BLAZE, level);
        ServerPlayer player = QuestionArena.createFakePlayer(
                server, level, "Q0948Player", QuestionArena.ORIGIN, GameType.SURVIVAL, ctx);

        final String[] currentCase = new String[]{""};
        final Event.Result[] forcedResult = new Event.Result[]{Event.Result.DEFAULT};
        try (QuestionArena.EventScope events = QuestionArena.events()) {
            events.on((EntityMobGriefingEvent event) -> {
                if (event.getEntity() != blaze) {
                    return;
                }
                if (forcedResult[0] != Event.Result.DEFAULT) {
                    event.setResult(forcedResult[0]);
                }
                JsonObject data = new JsonObject();
                data.addProperty("case", currentCase[0]);
                data.addProperty("result", event.getResult().name());
                ctx.recordEvent("EntityMobGriefingEvent", data);
            });

            // Case 1: gamerule=true, event DENY -> Forge blocks fire, reverted vanilla places fire.
            runCase(ctx, server, level, mobGriefing, currentCase, forcedResult,
                    "mob_rule_true_event_deny", blaze, true, Event.Result.DENY);

            // Case 2: gamerule=false, event ALLOW -> Forge places fire, reverted vanilla blocks fire.
            runCase(ctx, server, level, mobGriefing, currentCase, forcedResult,
                    "mob_rule_false_event_allow", blaze, false, Event.Result.ALLOW);

            // Case 3: gamerule=true, event DEFAULT -> places fire.
            runCase(ctx, server, level, mobGriefing, currentCase, forcedResult,
                    "mob_rule_true_event_default", blaze, true, Event.Result.DEFAULT);

            // Case 4: non-Mob owner (player) -> always places fire without event.
            runCase(ctx, server, level, mobGriefing, currentCase, forcedResult,
                    "player_owner", player, false, Event.Result.DENY);
        } finally {
            mobGriefing.set(savedMobGriefing, server);
            level.setBlock(FIRE_POS, Blocks.AIR.defaultBlockState(), 3);
            blaze.discard();
        }
    }

    private static void runCase(ScenarioContext ctx, MinecraftServer server, ServerLevel level,
                                GameRules.BooleanValue mobGriefing, String[] currentCase,
                                Event.Result[] forcedResult, String caseName, Entity owner,
                                boolean ruleValue, Event.Result resultOverride) {
        currentCase[0] = caseName;
        forcedResult[0] = resultOverride;
        mobGriefing.set(ruleValue, server);
        level.setBlock(HIT_POS, Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(FIRE_POS, Blocks.AIR.defaultBlockState(), 3);

        TestableFireball fireball = new TestableFireball(level, owner);
        BlockHitResult hit = new BlockHitResult(
                new Vec3(HIT_POS.getX() + 0.5D, HIT_POS.getY() + 1.0D, HIT_POS.getZ() + 0.5D),
                Direction.UP, HIT_POS, false);
        fireball.callOnHitBlock(hit);
        boolean placedFire = level.getBlockState(FIRE_POS).is(Blocks.FIRE);
        fireball.discard();

        JsonObject out = new JsonObject();
        out.addProperty("case", caseName);
        out.addProperty("placedFire", placedFire);
        ctx.recordReturn("SmallFireball.onHitBlock", out);
    }

    private static final class TestableFireball extends SmallFireball {
        TestableFireball(ServerLevel level, Entity owner) {
            super(EntityType.SMALL_FIREBALL, level);
            this.setOwner(owner);
        }

        void callOnHitBlock(BlockHitResult hit) {
            this.onHitBlock(hit);
        }
    }
}
